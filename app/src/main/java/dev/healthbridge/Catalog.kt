package dev.healthbridge

import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import java.time.*
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.*

internal val comparisons = listOf("steps","distance","active_time","active_calories","total_calories","floors_climbed","water_intake","energy_scores","heart_rate","blood_oxygen","skin_temperature","sleep_trends")
private val singleDay = setOf("get_meal","get_meal_diary","get_activity_goals","get_sleep_goals","get_nutrition_goals")
private val singleWorkout = setOf("get_workout_route","get_workout_details")
private val noInput = setOf("get_health_profile","get_metric_availability")
internal val privateTools = setOf("get_workout_route","get_health_profile")
internal val catalog = linkedMapOf(
    "get_weekly_summary" to "Use for weekly health summaries, the last seven days or a partial week. Daily activity, sleep, heart rate and energy plus all logged meals and available nutrients for one phone-local window. $intakeRule",
    "get_steps" to "Daily step counts from Samsung Health. Plot steps by local date, leaving missing days blank. For goal targets use get_activity_goals.",
    "get_distance" to "Total distance in meters by local day across daily activity. Show a distance trend, using kilometers for longer distances.",
    "get_active_time" to "Active time in minutes per day. Compare active minutes across dates without treating missing values as sedentary days.",
    "get_active_calories" to "Activity calories burned per day in kcal. Use this for active energy and use get_total_calories for overall expenditure.",
    "get_total_calories" to "Daily total calories burned in kcal, including active energy. Do not add the active calorie series to this total.",
    "get_floors_climbed" to "Daily floors climbed as reported by Samsung Health. Show a dated column chart and preserve partially climbed floors.",
    "get_water_intake" to "Recorded water intake in milliliters per day. Show a hydration chart. Compare with the separately stored water goal only if available.",
    "get_heart_rate" to "Daily measured heart rate statistics in bpm including low, mean, peak, latest and sample count. These are not resting heart rate.",
    "get_blood_oxygen" to "Daily blood oxygen measurements in percent. Show minimum, mean, maximum and count. Preserve days without samples as gaps.",
    "get_skin_temperature" to "Daily skin temperature ranges and means in Celsius. Separate skin measurements from measured body temperature.",
    "get_body_temperature" to "Body thermometer records in degrees Celsius with timestamps. Use for body temperature, separate from overnight skin readings.",
    "get_blood_pressure" to "Recorded blood pressure readings in mmHg with pulse when present. Pair systolic and diastolic from the same reading.",
    "get_blood_glucose" to "Samsung blood glucose in mmol/L with timestamps and meal context. Use nextOffset with the same dates for older samples.",
    "get_energy_scores" to "Samsung Energy Score by local date. Present dated scores without inventing missing values or deriving a new clinical score.",
    "get_sleep_apnea" to "Return dated Samsung sleep apnea detection signs exactly as reported. Empty results do not indicate absence of a condition.",
    "get_irregular_rhythm_notifications" to "Return recorded Samsung irregular heart rhythm notifications by timestamp. Show the reported status without diagnosing a rhythm.",
    "get_sleep_stages" to "Stage-by-stage sleep timeline with start, end and minutes. Group by wake date. Use for a hypnogram or a detailed night view.",
    "get_workout_details" to "Detailed exercise session including pace inputs, speed, cadence, elevation, power, VO2 max and heart rate where available. Pass start from get_workouts.",
    "get_workout_route" to "Retrieve a sampled GPS path for one explicitly requested workout using its exact start from get_workouts. Requires separate location access. Do not infer addresses.",
    "get_body_history" to "Body composition measurements across selected dates, including weight, fat, muscle, water, BMI and metabolic rate if measured.",
    "get_samsung_nutrition" to "Only for an explicit Samsung food history request. Never use for daily or weekly summaries, intake totals, missing meals or fallback. Requires Samsung food history sharing for this agent. Keep this source separate from Health Connect meals to avoid duplicate counts.",
    "get_meal" to "Find meals in Health Connect only. Read one phone-local date, optionally just breakfast, lunch, dinner, snack or unknown. Return matching entries and their totals. Never saves anything. Use log_nutrition only when explicitly asked to log food.",
    "get_meal_diary" to "Read the Health Connect food diary for one local day, with meal groups, calories, macros and IDs. Only loggedByHealthBridge entries can be removed.",
    "get_macro_trends" to "Daily Health Connect nutrition totals for calories, protein, carbs and fat. Use totals once for the entire period. Rows are a breakdown. Never combine with meals or other summaries. Missing diary days stay empty.",
    "get_activity_goals" to "Read stored daily goals for steps, active minutes and active calories as of the chosen date. No goal is inferred from activity.",
    "get_sleep_goals" to "Read stored bedtime and wake-up goals as local clock times for the chosen date. These are targets, separate from observed sleep.",
    "get_nutrition_goals" to "Read Samsung calorie and water goals in kcal and mL as of the selected date. Never invent a daily calorie budget.",
    "get_health_profile" to "Read available Samsung profile information with explicit phone access. Use only when the user requests their personal profile.",
    "get_metric_availability" to "Show current permission status for every supported Samsung data type plus Health Connect nutrition and optional HRV, resting and respiratory access. Granted access does not guarantee recorded samples.",
    "get_period_comparison" to "Compare the average daily value of a selected metric against the immediately preceding equal-length period. Report observed days, delta and percent change.",
    "get_activity_trends" to "Daily step count, active minutes, active energy, total energy and distance side by side. Use for multi-metric weekly or monthly trends.",
    "get_workout_summary" to "Group workouts by sport for the selected period. Return session counts, duration, measured distance and calories for a training breakdown.",
    "get_sleep_trends" to "Compare nights by wake date with recorded sleep duration, score and stage minutes. Use for weekly sleep patterns and scores.",
    "get_meal_preview" to "Preview a meal or drink without saving. Check caffeine source, estimated range and time. Include serving, kcal, macros, fiber_g and sodium_mg when known. Confirm estimates before log_nutrition."
)

private fun field(kind: String, text: String) = buildJsonObject {
    put("type",kind); put("description",text)
}

internal fun extraTools(meal: ToolSchema) = catalog.map { (name, description) ->
    val needsStart = name in singleWorkout
    val max = limitFor(name)
    val props = buildJsonObject {
        when (name) {
            in noInput, "get_meal_preview" -> Unit
            in singleDay -> {
                put("date",dayProperty)
                if(name=="get_meal") putJsonObject("meal_type") {
                    put("type","string")
                    put("description","Optional meal category. Omit to include all meals for this date.")
                    putJsonArray("enum") { mealNames.forEach { add(it) } }
                }
            }
            in singleWorkout -> put("start", field("string","Exact ISO timestamp in the start field of get_workouts, including the time zone."))
            else -> {
                putJsonObject("days") {
                    put("type","integer"); put("minimum",1); put("maximum",max)
                    put("description","Trailing local calendar days through end_date, default 7. Omit when providing start_date.")
                }
                put("start_date",field("string","First local date, YYYY-MM-DD inclusive. Up to $max days. Omit days if supplied."))
                put("end_date",field("string","Last local date, YYYY-MM-DD inclusive. Defaults to today on the phone."))
                if (name=="get_blood_glucose") putJsonObject("offset") {
                    put("type","integer"); put("minimum",0);put("maximum",Int.MAX_VALUE)
                    put("description","Offset from the previous nextOffset. Defaults to zero, newest first.")
                }
                if (name=="get_period_comparison") putJsonObject("metric") {
                    put("type","string"); put("default","steps");put("description","One series to compare over two equal periods.")
                    putJsonArray("enum") { comparisons.forEach { add(it) } }
                }
            }
        }
    }
    Definition(name,description,if (name=="get_meal_preview") ToolSchema(
        properties=JsonObject(meal.properties.orEmpty() - "entry_id"), required=meal.required
    ) else ToolSchema(
        properties=props, required=if(needsStart) listOf("start") else null))
}

private fun limitFor(tool:String) = when(tool) {
    "get_weekly_summary" -> 7
    "get_sleep_stages" -> 14
    "get_period_comparison" -> 45
    "get_macro_trends", "get_samsung_nutrition", "get_heart_rate", "get_blood_oxygen", "get_skin_temperature" -> 31
    else -> 90
}
internal fun window(tool:String,args:JsonObject,now:ZonedDateTime):Command.Window {
    fun str(key:String):String? {
        if (key !in args) return null
        val p=args[key] as? JsonPrimitive
        require(p!=null && p.isString && p.content.isNotBlank()) { "Expected a valid $key." }
        return p.content
    }
    if (tool in singleWorkout) {
        val session=try { Instant.parse(str("start") ?: errorStart()) } catch (_:DateTimeException) { errorStart() }
        require(session<=now.toInstant()) { "Use a past workout start." }
        val d=session.atZone(now.zone).toLocalDate()
        return Command.Window(tool,d,d,session=session,zone=now.zone)
    }
    val last=mealTime(str("date") ?: str("end_date"),now).toLocalDate()
    require(!("days" in args && "start_date" in args)) { "Choose days or start_date." }
    val max=limitFor(tool)
    val count=if ("days" in args) (args["days"] as? JsonPrimitive)?.takeUnless{it.isString}?.intOrNull
        else if (tool in singleDay || tool in noInput) 1 else 7
    require(count!=null && count in 1..max) { "Use 1 to $max days." }
    val first=str("start_date")?.let { mealTime(it,now).toLocalDate() } ?: last.minusDays(count-1L)
    require(ChronoUnit.DAYS.between(first,last) in 0L until max.toLong()) { "Use 1 to $max days in calendar order." }
    val metric=str("metric") ?: "steps"
    require(metric in comparisons) { "Unknown comparison metric." }
    val offset=if("offset" in args)(args["offset"] as? JsonPrimitive)?.takeUnless{it.isString}?.intOrNull else 0
    require(offset!=null && offset>=0) { "Use a nonnegative offset from nextOffset." }
    val type=str("meal_type")
    require(type==null || type in mealNames) { "Use breakfast, lunch, dinner, snack or unknown." }
    return Command.Window(tool,first,last,metric,offset=offset,mealType=type,zone=now.zone)
}
private fun errorStart(): Nothing = throw IllegalArgumentException("Supply the exact start timestamp from get_workouts.")
