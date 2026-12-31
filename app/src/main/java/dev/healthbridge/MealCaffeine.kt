package dev.healthbridge

import androidx.health.connect.client.records.NutritionRecord
import java.time.*
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.math.round
import kotlinx.serialization.json.*

internal data class MealDrink(
    val mg: Double? = null, val estimated: Boolean = false, val at: ZonedDateTime? = null,
    val servingMl: Double? = null, val profile: String? = null, val entryId: String? = null
)

internal fun JsonObjectBuilder.drinkProperties() {
    putJsonObject("caffeine_mg") {
        put("type","number"); put("minimum",0); put("maximum",5000)
        put("description","Total caffeine in mg across this entire entry. Use a label when available. Use 0 only if confirmed caffeine-free. Omit for automatic profile or drink estimates. Never log the same dose twice.")
    }
    putJsonObject("caffeine_estimated") {
        put("type","boolean"); put("description","Set true for an estimate supplied in caffeine_mg. Omit both to let HealthBridge estimate.")
    }
    putJsonObject("consumed_at") {
        put("type","string"); put("format","date-time")
        put("description","Actual consumption timestamp with UTC offset, e.g. 2026-01-03T09:15:00+05:30. Must agree with date in phone time. Omit if unknown.")
    }
    putJsonObject("serving_ml") {
        put("type","number"); put("exclusiveMinimum",0); put("maximum",10000)
        put("description","Total volume consumed in mL for one drink type. Omit if unknown. Does not scale an explicit caffeine_mg.")
    }
    putJsonObject("beverage_profile") {
        put("type","string"); put("minLength",1); put("maxLength",100)
        put("description","Exact saved drink name. Omit for automatic matching. For several drinks give the combined caffeine_mg instead.")
    }
    putJsonObject("entry_id") {
        put("type","string"); put("minLength",1); put("maxLength",100)
        put("description","Unique opaque ID per serving, reused verbatim for retries only. Give each additional serving a different ID.")
    }
}

internal fun parseMealDrink(args: JsonObject, now: ZonedDateTime, date: String?,
                            string: (String) -> String, amount: (String) -> Double): MealDrink {
    val mg = args["caffeine_mg"]?.let { amount("caffeine_mg") }
    require(mg == null || mg <= 5000) { "Use 0 to 5000 mg for this entry." }
    val estimated = args["caffeine_estimated"]?.let {
        require(it is JsonPrimitive && !it.isString && it.booleanOrNull != null && mg != null) {
            "Use a boolean caffeine_estimated only with caffeine_mg."
        }
        it.boolean
    } ?: false
    val ml = args["serving_ml"]?.let { amount("serving_ml") }
    require(ml == null || (ml > 0 && ml <= 10000)) { "Use a positive serving_ml up to 10000." }
    val at = args["consumed_at"]?.let {
        val parsed = try { OffsetDateTime.parse(string("consumed_at")).atZoneSameInstant(now.zone) }
        catch (_: DateTimeParseException) { throw IllegalArgumentException("Give consumed_at with a UTC offset.") }
        require(!parsed.isAfter(now)) { "Consumption time cannot be in the future." }
        require(date == null || parsed.toLocalDate().toString() == date) { "Consumption time must match the phone-local date." }
        parsed
    }
    fun text(key: String) = args[key]?.let { string(key).also { require(it.length <= 100) { "$key is too long." } } }
    return MealDrink(mg, estimated, at, ml, text("beverage_profile"), text("entry_id"))
}

internal data class MealCaffeine(
    val mg: Double, val source: String, val estimated: Boolean, val timeEstimated: Boolean,
    val lowMg: Double? = null, val highMg: Double? = null
)

private const val PROFILE = "Saved profile"
private const val DRINK = "Drink estimate"
private const val GIVEN = "Provided"
private const val FREE = "Caffeine-free"
private const val EXTERNAL = "Health Connect"
private fun tenth(x: Double) = round(x * 10) / 10

private fun dose(mg: Double, source: String, estimated: Boolean, timeEstimated: Boolean): MealCaffeine {
    require(mg in 0.0..5000.0) { "Check beverage size or give the total caffeine_mg." }
    // A sensitivity scenario for drink estimates only. This is not a confidence interval.
    val range = source == DRINK || (source == PROFILE && estimated)
    return MealCaffeine(mg, source, estimated, timeEstimated,
        if (range) tenth(mg * .5) else null, if (range) tenth(mg * 1.5) else null)
}

private val separators = Regex("""[^\p{L}\p{M}\p{N}.]+|(?<!\d)\.|\.(?!\d)""")
private val clockTime = Regex("""(?<!\d)\d{1,2}:\d{1,2}(?::\d{1,2})?\s*(?:am|pm)?(?!\d)|\b(?:at|around) \d{1,2}\b(?!\.)""")
private val fraction = Regex("""(?<![\d./])(?:(\d{1,2})\s+)?(\d{1,2})\s*[/⁄]\s*(\d{1,2})(?![\d./])""")
private val shortFraction = Regex("""(\d{0,2})\s*([¼½¾])""")
private fun normalize(s: String): String {
    // Read times and fractions before punctuation is removed. "10:30" must never become 30 cups.
    val withoutTime = clockTime.replace(s.lowercase(Locale.ROOT)," time ")
    val decimal = fraction.replace(withoutTime) {
        val denominator = it.groupValues[3].toDouble()
        if (denominator == 0.0) "0" else
            ((it.groupValues[1].toDoubleOrNull() ?: 0.0) + it.groupValues[2].toDouble()/denominator).toString()
    }
    val text = shortFraction.replace(decimal) {
        val extra = when (it.groupValues[2]) { "¼" -> .25; "½" -> .5; else -> .75 }
        " " + ((it.groupValues[1].toDoubleOrNull() ?: 0.0) + extra).toString()
    }
    return text.replace(Regex("""(?<![\p{L}\p{N}.])\.(?=\d)"""), "0.")
        .replace(Regex("""(?<=\d),(?=\d\b)"""), ".")
        .replace(separators," ").trim().replace(Regex(" +")," ")
}
private val free = Regex("""\b(?:caffeine free|no caffeine|zero caffeine|uncaffeinated)\b""")
private val skip = Regex("""\b(?:decaf(?:feinated)?|de caf|herbal|chamomile|peppermint|rooibos|chicory|half caf|hibiscus|tulsi|matcha|turmeric latte|golden latte|tea time|tea leaves|tea powder|tea bags?|(?:coffee|tea) (?:cakes?|biscuits?|cookies?|ice cream|flavou?red|powder|beans?|grounds?|candy|extract|syrup))\b""")
private val negative = Regex("""\b(?:without|no|not|skip|skipped|avoided|did not drink|didn t drink)\s*(?:(?:a|the|my|any|more|morning|evening|regular|usual|hot|cold|iced|cup|of)\s+)*$""")
private val beforeVolume = Regex("""(?<![\p{L}\p{N}.])(\d{1,5}(?:\.\d+)?)\s*ml\s*(?:of\s*)?$""")
private val afterVolume = Regex("""^\s*(\d{1,5}(?:\.\d+)?)\s*ml\b(?!\s+(?:milk|water|cream|juice))""")
private val beforeCount = Regex("""(?<![\p{L}\p{N}.])(\d{1,2}(?:\.\d+)?|one|two|three|double|half)\s*(?:x|cups?|mugs?|cans?|glasses|shots?|servings?|kulhads?)?\s*(?:of\s+)?(?:(?:hot|cold|small|large|homemade|strong)\s+)*$""")
private val afterCount = Regex("""^\s*(?:x\s*(\d{1,2}(?:\.\d+)?)\b|(\d{1,2}(?:\.\d+)?|one|two|three|half)\s*(?:cups?|mugs?|cans?|glasses|shots?|servings?|kulhads?)\b)""")

// Reference portions: https://www.efsa.europa.eu/en/topics/topic/caffeine
// Green tea: https://www.fda.gov/consumers/consumer-updates/spilling-beans-how-much-caffeine-too-much
// Chai uses black tea as a proxy. A milk coffee uses one espresso serving, independent of milk volume.
private enum class Drink(val words: String, val mg: Double, val ml: Double?) {
    GREEN("green tea",37.0,355.0),
    TEA("chai latte|(?:black |milk |masala |iced |adrak |elaichi |cutting |ginger |मसाला |अदरक )?(?:tea|chai|चाय)",50.0,220.0),
    ESPRESSO("espresso",80.0,60.0),
    MILK_COFFEE("latte|cappuccino|flat white|americano|mocha(?: latte)?",80.0,null),
    COFFEE("(?:black |filter |brewed |iced |cold |milk |south indian filter )?(?:coffee|कॉफी)",90.0,200.0),
    COLA("coca cola|cola|coke|pepsi",40.0,355.0),
    ENERGY("energy drink|red bull",80.0,250.0);
    val pattern = Regex("""(?<![\p{L}\p{M}\p{N}])(?:$words)(?![\p{L}\p{M}\p{N}])""")
}
private val drinkWords = Regex(Drink.entries.joinToString("|") { it.pattern.pattern })

// Same identity rule as WellnessStore. A-B and A B are distinct recipes.
private fun profileKey(raw: String) = raw.trim().replace(Regex("\\s+")," ").lowercase(Locale.ROOT)
private val pairSeparator = Regex("""\s+(?:and|plus|और)\s+|\s*[+&,;]\s*""", RegexOption.IGNORE_CASE)

private fun drinkPair(meal: Command.Log, profiles: List<JsonObject>): MealCaffeine? {
    if (meal.drink.servingMl != null || meal.drink.profile != null) return null
    val parts = pairSeparator.split(meal.name)
    if (parts.size != 2) return null
    val drinks = parts.map { part ->
        val text = normalize(part)
        val token = drinkWords.findAll(text).singleOrNull() ?: return null
        val before = text.take(token.range.first)
        val after = text.drop(token.range.last + 1)
        if (!beforeCount.containsMatchIn(before) && !afterCount.containsMatchIn(after) &&
            !beforeVolume.containsMatchIn(before) && !afterVolume.containsMatchIn(after)) return null
        resolveCaffeine(meal.copy(name=part), profiles) ?: return null
    }
    val saved = drinks.all { it.source == PROFILE }
    return dose(drinks.sumOf { it.mg }, if (saved) PROFILE else DRINK, !saved || drinks.any { it.estimated },
        meal.drink.at == null)
}

internal fun resolveCaffeine(meal: Command.Log, profiles: List<JsonObject> = emptyList()): MealCaffeine? {
    val input = meal.drink
    val approximateTime = input.at == null
    input.mg?.let { return dose(it, GIVEN, input.estimated, approximateTime) }
    val name = normalize(meal.name)
    val candidates = drinkWords.findAll(name).toList()
    if (candidates.size == 2) return drinkPair(meal, profiles)
    if (candidates.size > 2) return null
    if (free.containsMatchIn(name)) return dose(0.0, FREE, false, approximateTime)
    val token = candidates.singleOrNull()
    val selected = input.profile?.let(::profileKey)
    val matches = profiles.mapNotNull { profile ->
        val exact = profileKey(profile.str("name").orEmpty())
        val key = normalize(exact)
        if (key.isBlank() && selected == null) return@mapNotNull null
        val position = " $name ".indexOf(" $key ")
        val span = position until (position + key.length)
        // A generic saved 'tea' should not override 'green tea' or a different beverage.
        val coversDrink = token == null || (token.range.first in span && token.range.last in span)
        if (selected?.let { exact == it } ?: (position >= 0 && coversDrink)) profile to span else null
    }
    val longest = matches.maxOfOrNull { it.second.last - it.second.first }
    val best = matches.filter { it.second.last - it.second.first == longest }
    val match = if (best.size <= 1) best.singleOrNull() else {
        val raw = profileKey(meal.name)
        val unambiguous = best.singleOrNull { (p, _) ->
            val key = Regex.escape(profileKey(p.str("name").orEmpty()))
            Regex("""(?<![\p{L}\p{M}\p{N}])$key(?![\p{L}\p{M}\p{N}])""").containsMatchIn(raw)
        }
        unambiguous ?: return null
    }
    if (selected != null && match == null) throw IllegalArgumentException("Unknown beverage_profile. Use the saved name or give caffeine_mg.")
    if (selected == null && skip.containsMatchIn(name)) return null
    if (match == null && token == null) return null
    val span = match?.second?.takeIf { it.first >= 0 } ?: token?.range
    val before = span?.let { name.take(it.first) }.orEmpty()
    val after = span?.let { name.drop(it.last + 1) }.orEmpty()
    val amountBefore = beforeCount.find(before)
    val volumeBefore = beforeVolume.find(before)
    val quantity = amountBefore ?: volumeBefore
    if (negative.containsMatchIn(before) || (quantity != null && negative.containsMatchIn(before.take(quantity.range.first)))) return null
    val volume = volumeBefore ?: afterVolume.find(after)
    val ml = input.servingMl ?: volume?.groupValues?.get(1)?.toDoubleOrNull()
    val number = amountBefore?.groupValues?.get(1)
        ?: afterCount.find(after)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }
    val count = when (number) {
        "two", "double" -> 2.0
        "three" -> 3.0
        "half" -> .5
        else -> number?.toDoubleOrNull() ?: 1.0
    }
    // Large casual numbers are often dates, clock times or menu labels. Ask for an explicit total.
    if (count <= 0.0 || count > 6.0 || ml == 0.0) return null
    val total = if (input.servingMl == null && ml != null && "each" in after) ml * count else ml
    if (match != null) {
        val profile = match.first
        val mg = requireNotNull(profile.num("mg")) { "Check the saved profile dose." }
        val unit = profile.num("serving_ml")?.takeIf { it > 0 }
        val multiplier = if (unit != null && total != null) total / unit else count
        val estimated = profile.str("estimated") != "false" || (total != null && total != unit)
        return dose(tenth(mg * multiplier), PROFILE, estimated, approximateTime)
    }
    val beverage = token?.let { t -> Drink.entries.first { it.pattern.matches(t.value) } } ?: return null
    val scale = if (total != null && beverage.ml != null) total / beverage.ml else count
    return dose(tenth(beverage.mg * scale), DRINK, true, approximateTime)
}

// Keep the concentration source and timing flags on the meal itself. No parallel dose
// database to drift when Health Connect deletes a meal. The ID never contains the food name.
internal fun mealIdentity(meal: Command.Log, at: ZonedDateTime): String {
    val input = meal.drink
    val identity = input.entryId?.let { "id/$it" } ?: run {
        val time = input.at?.toInstant()?.toEpochMilli() ?: (at.toEpochSecond() / 120)
        "auto/$time/${meal.type}/${profileKey(meal.name)}"
    }
    return "hbmeal1." + fingerprint(identity)
}

internal fun mealClientId(identity: String, info: MealCaffeine?, approximateTime: Boolean): String {
    val source = when (info?.source) {
        PROFILE -> if (info.estimated) 'p' else 'P'
        DRINK -> 'd'
        GIVEN -> if (info.estimated) 'g' else 'G'
        FREE -> 'F'
        else -> 'u'
    }
    return "$identity.$source" + if (approximateTime) "a" else "t"
}

internal fun NutritionRecord.mealFlag(): String? =
    metadata.clientRecordId?.takeIf { it.startsWith("hbmeal1.") }?.substringAfterLast('.')

internal fun NutritionRecord.caffeineInfo(): MealCaffeine? {
    val mg = caffeine?.inMilligrams?.takeIf { it.isFinite() && it >= 0 } ?: return null
    val flag = mealFlag()
    val approximate = flag?.endsWith("a") == true
    val code = flag?.firstOrNull()
    val source = when (code) {
        'P', 'p' -> PROFILE
        'd' -> DRINK
        'G', 'g' -> GIVEN
        'F' -> FREE
        else -> EXTERNAL
    }
    if (source == EXTERNAL || mg > 5000) return MealCaffeine(mg, EXTERNAL, false, approximate)
    return dose(mg, source, code == 'p' || code == 'g' || code == 'd', approximate)
}

internal fun FoodEntry.caffeineInfo(): MealCaffeine? =
    record.caffeineInfo() ?: values["caffeine_mg"]?.let { MealCaffeine(it, EXTERNAL, false, record.mealFlag()?.endsWith("a") == true) }

internal fun JsonObjectBuilder.caffeineFields(info: MealCaffeine?, approximate: Boolean) {
    put("time_estimated",info?.timeEstimated ?: approximate)
    put("caffeine_source",info?.source ?: "Unknown")
    if (info == null) return
    put("caffeine_mg",info.mg)
    if (info.source != EXTERNAL) put("caffeine_estimated",info.estimated)
    if (info.lowMg != null && info.highMg != null) {
        put("caffeine_low_mg",info.lowMg); put("caffeine_high_mg",info.highMg)
        put("caffeine_note","Illustrative half to one and a half times the estimate. Actual caffeine varies with recipe and serving.")
    }
}

internal fun NutritionRecord.sameMeal(other: NutritionRecord, approximateTime: Boolean): Boolean {
    if (metadata.clientRecordId != other.metadata.clientRecordId || name != other.name || mealType != other.mealType) return false
    if (!approximateTime && startTime.toEpochMilli() != other.startTime.toEpochMilli()) return false
    val actual = nutrients()
    val expected = other.nutrients()
    return actual.keys == expected.keys && expected.all { (k,v) -> kotlin.math.abs(actual.getValue(k)-v) < 1e-6 }
}
