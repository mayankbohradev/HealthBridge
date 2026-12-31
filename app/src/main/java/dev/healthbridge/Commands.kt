package dev.healthbridge

import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import java.time.*
import java.time.format.DateTimeParseException
import kotlinx.serialization.json.*

internal sealed interface Command {
    data class Window(val tool:String,val first:LocalDate,val last:LocalDate,val metric:String="steps",val session:Instant?=null,val offset:Int=0,val mealType:String?=null,val zone:ZoneId=ZoneId.systemDefault()) : Command
    data class Wellness(val tool:String, val args:JsonObject, val first:LocalDate, val last:LocalDate,
        val at:Instant, val zone:ZoneId) : Command
    data class Preview(val meal: Log) : Command
    data class Summary(val date: LocalDate, val zone:ZoneId) : Command
    data class Query(val tool: String, val count: Int) : Command
    data class Log(val type: String, val name: String, val calories: Double, val protein: Double,
                   val carbs: Double, val fat: Double, val date: String?,
                   val fiberGrams: Double? = null, val sodiumMg: Double? = null,
                   val drink: MealDrink = MealDrink()) : Command
    data class Delete(val id: String) : Command
}

internal val mealNames = listOf("breakfast", "lunch", "dinner", "snack", "unknown")
internal data class Definition(
    val name: String, val description: String, val schema: ToolSchema,
    val countKey: String? = null, val fallback: Int = 0, val max: Int = 0,
)
internal val dayProperty = buildJsonObject {
    put("type", "string")
    put("format", "date")
    put("description", "Local YYYY-MM-DD, today or earlier. Defaults to today.")
}
private val macros = listOf("calories", "protein_g", "carbs_g", "fat_g")
private fun countTool(name: String, description: String, key: String, default: Int, max: Int) =
    Definition(name, description, ToolSchema(properties = buildJsonObject {
        putJsonObject(key) {
            put("type", "integer"); put("description", "Number of $key to include. Default $default and maximum $max.")
            put("minimum", 1)
            put("maximum", max)
            put("default", default)
        }
    }), key, default, max)

private val original = listOf(
    Definition("get_daily_summary", "Use for daily health summaries by phone date. Steps, active energy, sleep, heart rate and Energy Score plus all Health Connect meals and nutrients. $intakeRule",
        ToolSchema(properties = buildJsonObject { put("date", dayProperty) })),
    countTool("get_sleep_analysis", "Nightly sleep with bedtime, wake time, duration and minutes per stage plus skin temperature in Celsius by day. Sleep belongs to the wake date.", "days", 7, 30),
    countTool("get_workouts", "Recent exercise sessions with start, duration, distance, kcal and heart rate. Pass start unchanged to get_workout_details or get_workout_route.", "days", 14, 90),
    countTool("get_body_composition", "Latest body composition readings with timestamps, weight, muscle, fat, basal metabolic rate, BMI and total body water when available.", "limit", 5, 100),
    countTool("get_vitals_snapshot", "Recent heart rate and blood oxygen statistics (mean, range, sample count and latest reading time) plus Samsung daily Energy Scores.", "hours", 24, 720),
    Definition("log_nutrition", "Save a requested meal or beverage to Health Connect only. Confirm estimated portions and macros. Include fiber_g, sodium_mg, caffeine_mg and consumed_at when known. Omit unknowns. Caffeine is automatic for recognized drinks. Never add a second caffeine event. Reuse entry_id on retries and check get_meal_diary.",
        ToolSchema(properties = buildJsonObject {
            putJsonObject("meal_type") {
                put("type", "string")
                put("description","Meal occasion. Use unknown only when unspecified."); putJsonArray("enum") { mealNames.forEach { add(it) } }
            }
            putJsonObject("food_name") { put("type", "string"); put("minLength", 1); put("maxLength", 300); put("description","Meal name with portion, for example 1 bowl of dal.") }
            macros.forEach { key ->
                putJsonObject(key) { put("type", "number"); put("minimum", 0); put("maximum", 100000); put("description",if(key=="calories") "Total energy for the serving in kcal." else "Total grams for the serving.") }
            }
            for ((key,description) in mapOf(
                "fiber_g" to "Dietary fibre in grams for the entire serving. Omit if unknown.",
                "sodium_mg" to "Sodium in milligrams for the entire serving, distinct from salt weight. Omit if unknown."
            )) putJsonObject(key) {
                put("type","number"); put("minimum",0); put("maximum",100000); put("description",description)
            }
            drinkProperties()
            put("date", buildJsonObject {
                dayProperty.forEach { (k,v) -> put(k, v) }
                putJsonArray("type") { add("string"); add("null") }
            })
        }, required = listOf("meal_type", "food_name") + macros)),
    Definition("delete_nutrition_log", "Remove one HealthBridge meal by its record_id only on explicit request. Open HealthBridge and approve within 32 seconds. Check get_meal_diary afterwards.",
        ToolSchema(properties = buildJsonObject {
            putJsonObject("record_id") { put("type", "string"); put("minLength", 1) }
        }, required = listOf("record_id")))
)
internal val definitions = (original + extraTools(original.first { it.name == "log_nutrition" }.schema) + wellnessTools).associateBy { it.name }

internal fun dayWindow(day: LocalDate, zone: ZoneId) =
    day.atStartOfDay(zone).toInstant() to day.plusDays(1).atStartOfDay(zone).toInstant()

internal fun mealTime(dateStr: String?, now: ZonedDateTime): ZonedDateTime {
    if (dateStr == null) return now
    require(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(dateStr)) { "Use YYYY-MM-DD for date." }
    val date = try { LocalDate.parse(dateStr) } catch (_: DateTimeParseException) {
        throw IllegalArgumentException("Use a valid calendar date.")
    }
    require(!date.isAfter(now.toLocalDate())) { "Date cannot be in the future." }
    return if (date == now.toLocalDate()) now else date.atTime(12, 0).atZone(now.zone)
}

internal fun parseCall(name: String, args: JsonObject, now: ZonedDateTime): Command {
    val def = requireNotNull(definitions[name]) { "Unknown tool." }
    require(def.schema.properties.orEmpty().keys.containsAll(args.keys)) { "Unexpected parameter." }
    fun string(key: String): String {
        val value = args[key] as? JsonPrimitive
        require(value != null && value.isString && value.content.isNotBlank()) { "Provide a non-empty $key string." }
        return value.content.trim()
    }
    fun amount(key: String): Double {
        val field = args[key] as? JsonPrimitive
        val number = field?.takeUnless { it.isString }?.doubleOrNull
        require(number != null && number in 0.0..100000.0) { "$key must be a number between 0 and 100000." }
        return number
    }
    if (name in wellnessNames) return wellnessCommand(def,args,now)
    if (name=="get_meal_preview") return Command.Preview(parseCall("log_nutrition",args,now) as Command.Log)
    if (name in catalog) return window(name,args,now)
    val date = if ("date" !in args || (name == "log_nutrition" && args["date"] == JsonNull)) null else string("date")
    return when (name) {
        "get_daily_summary" -> Command.Summary(mealTime(date, now).toLocalDate(),now.zone)
        "log_nutrition" -> {
            mealTime(date, now)
            val type = string("meal_type")
            require(type in mealNames) { "Use breakfast, lunch, dinner, snack or unknown." }
            val food = string("food_name")
            require(food.length <= 300) { "Food name is too long." }
            Command.Log(type, food, amount("calories"), amount("protein_g"), amount("carbs_g"), amount("fat_g"), date,
                args["fiber_g"]?.let { amount("fiber_g") }, args["sodium_mg"]?.let { amount("sodium_mg") },
                parseMealDrink(args, now, date, ::string, ::amount))
        }
        "delete_nutrition_log" -> Command.Delete(string("record_id"))
        else -> {
            val key = requireNotNull(def.countKey)
            val value = args[key] as? JsonPrimitive
            val count = if (key in args) value?.takeUnless { it.isString }?.intOrNull else def.fallback
            require(count != null && count in 1..def.max) { "$key must be an integer from 1 to ${def.max}." }
            Command.Query(name, count)
        }
    }
}
