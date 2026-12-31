package dev.healthbridge

import java.time.*
import kotlin.math.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

internal const val learningKey = "caffeine-learning-v1"
private const val learnerVersion = 2
private const val lookback = 90L

// Compare one wake-to-sleep period per evening. The reference is the saved history-only
// prediction, independent of the drink and the sleep outcome. Exclude estimated times.
internal fun caffeineObservations(
    forecasts: List<JsonObject>, nights: List<JsonObject>, doses: List<JsonObject>, free: Set<String>,
    from: LocalDate, now: ZonedDateTime
): List<JsonObject> {
    val zone = now.zone
    val at = now.toInstant()
    fun JsonObject.instant(k: String) = OffsetDateTime.parse(str(k)).toInstant()
    val dates = nights.associateBy { it.str("date") }
    val intake = doses.filter { (it.num("mg") ?: 0.0) > 0 }.map { it.instant("time") to it }.filter { it.first <= at }
    val conflicts = free.intersect(intake.map { it.first.atZone(zone).toLocalDate().toString() }.toSet())
    return forecasts.asSequence().filter {
        it.str("zone") == zone.id && "actual" in it && "excluded" !in it &&
            it.instant("settledAt") <= at && it.str("version") == "1" &&
            it.instant("asOf").atZone(zone).toLocalDate().toString() == it.str("date")
    }.sortedBy { it.instant("asOf") }.distinctBy { it.str("date") }.mapNotNull { row ->
        val date = LocalDate.parse(row.str("date"))
        if (date < from || date >= now.toLocalDate()) return@mapNotNull null
        val previous = dates[date.toString()] ?: return@mapNotNull null
        val night = dates[date.plusDays(1).toString()] ?: return@mapNotNull null
        val wake = previous.instant("wakeTime")
        val actual = row.instant("actual")
        if (wake >= actual || actual != night.instant("bedtime") || actual <= row.instant("asOf") ||
            night.instant("wakeTime") > at) return@mapNotNull null
        val days = setOf(date.toString(),actual.minusNanos(1).atZone(zone).toLocalDate().toString())
        if (days.any { it in conflicts }) return@mapNotNull null
        val drinks = intake.filter { (t,_) -> t >= wake && t < actual }
        if (drinks.isEmpty() && !free.containsAll(days)) return@mapNotNull null
        if (drinks.any { it.second.str("timeEstimated") == "true" }) return@mapNotNull null
        val clock = LocalTime.parse(row["candidates"]?.jsonObject?.str("blend") ?: return@mapNotNull null)
        val reference = date.plusDays(if (clock.hour < 12) 1 else 0).atTime(clock).atZone(zone)
        val late = drinks.any { it.first >= reference.minusHours(9).toInstant() }
        val minutes = night.num("minutes") ?: return@mapNotNull null
        buildJsonObject {
            put("date",date.toString())
            put("late",late)
            put("estimated",drinks.any { it.second.str("estimated") == "true" })
            put("delay",Duration.between(reference.toInstant(),actual).toMinutes())
            put("minutes",minutes)
        }
    }.toList()
}

// A reproducible timing preference, never a fitted biological half-life. A change can
// only move planning earlier. Each independent block must show the same association.
internal fun caffeineLearning(rows: List<JsonObject>, day: LocalDate): JsonObject {
    val usable = rows.filter {
        LocalDate.parse(it.str("date")) in day.minusDays(lookback)..day.minusDays(1)
    }.distinctBy { it.str("date") }.sortedBy { it.str("date") }
    val recent = usable.takeLast(28)
    fun contrast(group: List<JsonObject>, minimum: Int): Pair<Double,Double>? {
        val (late,early) = group.partition { it.str("late") == "true" }
        if (min(late.size,early.size) < minimum) return null
        fun delta(k: String) = median(late.map { it.num(k)!! })!! - median(early.map { it.num(k)!! })!!
        return delta("delay") to -delta("minutes")
    }
    val proposal = if (recent.size >= 7) contrast(recent,3) else null
    val blocks = if (recent.size == 28) recent.chunked(14).mapNotNull { contrast(it,4) } else emptyList()
    fun minutes(delta: Double) = (floor(delta/15).toInt().coerceIn(0,6))*15
    val repeatDelay = if (blocks.size == 2) minutes(blocks.minOf { it.first }) else 0
    val repeatLoss = if (blocks.size == 2) minutes(blocks.minOf { it.second }) else 0
    val adjustment = max(repeatDelay,repeatLoss)
    val status = when {
        adjustment > 0 -> "active"
        blocks.size == 2 -> "no_consistent_pattern"
        recent.size < 7 -> "collecting"
        proposal == null || recent.size == 28 -> "needs_variation"
        else -> "preview"
    }
    return buildJsonObject {
        put("version",learnerVersion)
        put("status",status)
        put("pairedNights",recent.size)
        put("lateNights",recent.count { it.str("late") == "true" })
        put("estimatedNights",recent.count { it.str("estimated") == "true" })
        put("requiredNights",28)
        put("comparableBlocks",blocks.size)
        put("adjustmentMinutes",adjustment)
        proposal?.let { put("previewMinutes",minutes(max(it.first,it.second))) }
        if (adjustment > 0) put("pattern",if (repeatDelay >= repeatLoss) "later_sleep" else "shorter_sleep")
        put("note","Compares later intake with earlier or confirmed caffeine-free periods. Observations can reflect other factors. No personal half-life is inferred.")
    }
}

private fun WellnessStore.learningData(now: ZonedDateTime): JsonObject? =
    get(learningKey)?.takeIf { it.str("zone") == now.zone.id && it.str("version") == learnerVersion.toString() &&
        Instant.parse(it.str("asOf")) <= now.toInstant() }

// Bound the reads to days with a saved outcome. A sparse history can span more
// than 28 calendar days. Never reconstruct a forecast after seeing the outcome.
internal fun caffeineHistoryStart(saved: List<JsonObject>, now: ZonedDateTime): LocalDate? {
    val day = now.toLocalDate()
    return saved.asSequence().filter {
        it.str("zone") == now.zone.id && "actual" in it && "excluded" !in it
    }.map { LocalDate.parse(it.str("date")) }
        .filter { it in day.minusDays(lookback)..day.minusDays(1) }.minOrNull()
}

// Rebuild available nights after settlement to pick up corrections and removals.
internal suspend fun BridgeApp.refreshCaffeineLearning(now: ZonedDateTime): Boolean {
    if (now.hour < 14 || !bedtimeEnabled(this)) return true
    val day = now.toLocalDate()
    val previous = wellnessStore.learningData(now)
    val saved = wellnessStore.get(forecastKey)?.objects("forecasts").orEmpty()
    val latest = saved.filter { it.str("zone") == now.zone.id && "actual" in it }
        .maxOfOrNull { Instant.parse(it.str("settledAt")) }?.toString()
    if (previous?.str("date") == day.toString() && previous.str("lastScore") == latest) return true
    suspend fun load(from: LocalDate): List<JsonObject>? {
        val q = Command.Wellness("get_caffeine_window",JsonObject(emptyMap()),from,day,now.toInstant(),now.zone)
        val sleep = samsung.sleep(from,day.plusDays(1),now.zone)
        if ("error" in sleep || sleep.objects("records").isEmpty()) return null
        val logs = wellnessStore.logs()
        val sources = linkedMapOf<String,JsonElement>()
        val events = connect.caffeine(q,logs,q.begin,sources)
        if (sources["nutrition"]?.jsonPrimitive?.content !in setOf("available","no records")) return null
        return caffeineObservations(saved,classifiedSleeps(sleep.objects("records"),now.zone,q.at),events,
            caffeineFreeDates(logs,q,includeProvisional=false).toSet(),from,now)
    }
    return workPower.during(ActiveWork.Learning) {
        val from = caffeineHistoryStart(saved,now)
        val observations = if (from == null) emptyList() else load(from) ?: run {
            // A phone can deny the longer history read. Retry the shorter range without new permissions.
            val recent = day.minusDays(28)
            if (from >= recent) return@during false
            val fresh = load(recent) ?: return@during false
            previous?.objects("observations").orEmpty().filter {
                LocalDate.parse(it.str("date")) in from..recent.minusDays(1)
            } + fresh
        }
        currentCoroutineContext().ensureActive()
        if (bedtimeEnabled(this)) wellnessStore.saveForecastData(learningKey,buildJsonObject {
            put("version",learnerVersion)
            put("date",day.toString())
            put("asOf",now.toInstant().toString())
            put("zone",now.zone.id)
            put("lastScore",latest)
            put("observations",JsonArray(observations))
            put("model",caffeineLearning(observations,day))
        })
        true
    }
}

internal fun WellnessStore.cutoffContext(
    now: ZonedDateTime, wake: ZonedDateTime?, enabled: Boolean, sleep: Boolean, intake: Boolean
): JsonObject = buildJsonObject {
    val day = caffeineDay(now.toInstant(),now.zone,wake)
    if (enabled && sleep) {
        val row = get(forecastKey)?.objects("forecasts")?.filter {
            it.str("zone") == now.zone.id && it.str("date") == day.toString() &&
                Instant.parse(it.str("asOf")) <= now.toInstant()
        }?.maxByOrNull { Instant.parse(it.str("asOf")) }
        if (row != null) put("forecast",JsonObject(row.filterKeys {
            it in setOf("zone","date","asOf","bedtimeAt","stage")
        }))
    }
    val state = when {
        !enabled -> "disabled"
        !sleep || !intake -> "unavailable"
        else -> null
    }
    val data = if (state == null) learningData(now) else null
    val stale = data != null && LocalDate.parse(data.str("date")) < now.toLocalDate().minusDays(1)
    val model = when {
        state != null || stale -> buildJsonObject { put("status",state ?: "stale") }
        data != null -> JsonObject(data.getValue("model").jsonObject + ("updatedAt" to data.getValue("asOf")))
        else -> caffeineLearning(emptyList(),day)
    }
    put("learning",model)
}
