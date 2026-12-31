package dev.healthbridge

import java.time.*
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

private const val MIN_NIGHTS = 10
private const val MIN_SIMILAR_MORNINGS = 5
private val earlyWake = LocalTime.of(6, 30)
private val maxGap = Duration.ofMinutes(30)
private val maxSpan = Duration.ofHours(14)

private data class SleepPart(
    val start: ZonedDateTime,
    val end: ZonedDateTime,
    val minutes: Long,
    val parts: Int = 1
) {
    // Label a night by its evening, even if bedtime was after midnight.
    val evening: LocalDate = if (start.hour >= 18) start.toLocalDate() else start.toLocalDate().minusDays(1)
    val complete: Boolean get() = end.toLocalDate() == evening.plusDays(1) &&
        end.hour in 1..13 && minutes >= 180 && Duration.between(start, end) <= maxSpan

    fun join(next: SleepPart): SleepPart? {
        val gap = Duration.between(end, next.start)
        if (evening != next.evening || gap.isNegative || gap > maxGap ||
            Duration.between(start, next.end) > maxSpan) return null
        // A short early evening sleep is ambiguous. Keep it separate from the main night.
        if (end.toLocalDate() == evening && end.hour < 22) return null
        return copy(end = next.end, minutes = minutes + next.minutes, parts = parts + next.parts)
    }
}

private fun JsonObject.timestamp(key: String): Instant? =
    str(key)?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }

private fun JsonObject.sleepPart(zone: ZoneId, at: Instant, durationKey: String): SleepPart? {
    val start = timestamp("bedtime") ?: return null
    val end = timestamp("wakeTime") ?: return null
    val elapsed = Duration.between(start, end)
    val local = start.atZone(zone)
    if (local.hour in 6..17 || end > at || elapsed.toMinutes() <= 0 || elapsed > maxSpan) return null
    val minutes = if (get(durationKey) == null || get(durationKey) == JsonNull) elapsed.toMinutes()
        else num(durationKey)?.toLong() ?: return null
    if (minutes !in 1..elapsed.toMinutes()) return null
    return SleepPart(local, end.atZone(zone), minutes)
}

private val partOrder = compareBy<SleepPart> { it.start }.thenByDescending { it.end }.thenByDescending { it.minutes }

internal fun classifiedSleeps(records: List<JsonObject>, zone: ZoneId, at: Instant): List<JsonObject> {
    val groups = records.mapNotNull { it.sleepPart(zone, at, "durationMinutes") }
        .sortedWith(partOrder).distinctBy { it.start to it.end }.groupBy { it.evening }
    return groups.values.mapNotNull { pieces ->
        val sessions = mutableListOf<SleepPart>()
        for (part in pieces) {
            val last = sessions.lastOrNull()
            if (last != null && part.end <= last.end && !part.complete) continue
            val merged = last?.join(part)
            if (merged == null) sessions.add(part) else sessions[sessions.lastIndex] = merged
        }
        val night = sessions.filter { it.complete }.maxByOrNull { it.minutes } ?: return@mapNotNull null
        buildJsonObject {
            put("date", night.end.toLocalDate().toString())
            put("bedtime", night.start.toOffsetDateTime().toString())
            put("wakeTime", night.end.toOffsetDateTime().toString())
            put("minutes", night.minutes)
            put("parts", night.parts)
        }
    }
}

private data class Night(val evening: LocalDate, val bedtime: Double, val wake: LocalTime) {
    val early get() = wake <= earlyWake
}

private class BedtimeHistory(input: JsonObject) {
    val zone: ZoneId = ZoneId.of(input.str("zone"))
    val at: Instant = requireNotNull(input.timestamp("asOf"))
    val today: LocalDate = at.atZone(zone).toLocalDate()
    val nights = input.objects("nights").mapNotNull { it.sleepPart(zone, at, "minutes") }
        .filter { it.complete && it.evening < today }
        .sortedWith(partOrder).distinctBy { it.evening }.map {
            Night(it.evening, clockDifference(it.start.toLocalTime(), LocalTime.MIDNIGHT), it.end.toLocalTime())
        }
}

private data class WakeError(val evening: LocalDate, val early: Boolean, val minutes: Double)

private data class Forecast(
    val count: Int,
    val spread: Int?,
    val legacy: Int?,
    val blend: Int?,
    val early: Boolean?,
    val examples: Int,
    val wake: Int?
)

private fun nearestFive(minutes: Double) = (minutes / 5).roundToInt() * 5
private fun clock(minutes: Int) = LocalTime.MIDNIGHT.plusMinutes(minutes.toLong()).hhmm()

private fun forecast(
    day: LocalDate, previous: List<Night>, errors: List<WakeError>
): Forecast {
    val month = previous.filter { it.evening >= day.minusDays(28) }
    val fortnight = month.filter { it.evening >= day.minusDays(14) }
    val week = fortnight.filter { it.evening >= day.minusDays(7) }
    val middle = median(month.map { it.bedtime })
    val spread = middle?.let { center -> nearestFive(median(month.map { abs(it.bedtime - center) })!!) }
    val legacy = if (fortnight.size >= MIN_NIGHTS) median(fortnight.map { it.bedtime })!!.roundToInt() else null
    val blend = if (month.size >= MIN_NIGHTS && week.size >= 3)
        nearestFive((middle!! + median(week.map { it.bedtime })!!) / 2) else null
    val early = week.lastOrNull { it.evening.plusDays(1) == day }?.early
    val similar = errors.filter { it.early == early && it.evening >= day.minusDays(90) }
    val adjustment = if (similar.size < MIN_SIMILAR_MORNINGS) 0
        else nearestFive(median(similar.map { it.minutes })!! / 2).coerceIn(-30, 30)
    return Forecast(month.size, spread, legacy, blend, early, similar.size, blend?.plus(adjustment))
}

// Use the same walk for live estimates and backtests. Each error becomes available only
// after its own forecast. A missing morning never inherits an earlier morning's wake time.
private fun BedtimeHistory.replay(score: (Night, Forecast) -> Unit = { _, _ -> }): Forecast {
    val errors = mutableListOf<WakeError>()
    for ((index, night) in nights.withIndex()) {
        val prediction = forecast(night.evening, nights.subList(0, index), errors)
        score(night, prediction)
        if (prediction.early != null && prediction.blend != null) {
            errors.add(WakeError(night.evening, prediction.early, night.bedtime - prediction.blend))
        }
    }
    return forecast(today, nights, errors)
}

private fun JsonObject.time(key: String) = str(key)?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
private fun JsonObject.enabled(key: String) = (get(key) as? JsonPrimitive)?.booleanOrNull == true

// These small, bounded adjustments are hypotheses for prospective scoring only.
// Do not reconstruct historical context from current phone state or today's plans.
private fun BedtimeHistory.contextAdjustments(signals: JsonObject, stage: String, base: Int): Map<String, Int> = buildMap {
    val evening = stage in setOf("evening", "night", "late", "late_update")
    val bedtime = signals.time("plannedBedtime")?.takeIf { it.hour !in 6..17 }
    val plannedWake = signals.time("plannedWake")?.takeIf { it.hour in 1..13 }
    val alarm = signals.timestamp("nextAlarm")?.atZone(zone)
        ?.takeIf { it.toLocalDate() == today.plusDays(1) && it.hour in 1..13 }?.toLocalTime()
    val wake = plannedWake ?: alarm
    if (bedtime != null) {
        val delta = clockDifference(bedtime, LocalTime.MIDNIGHT.plusMinutes(base.toLong()))
        put("Bedtime plan", nearestFive(delta / 2).coerceIn(-30, 30))
    } else if (wake != null) {
        val typical = median(nights.filter { it.evening >= today.minusDays(28) }
            .map { clockDifference(it.wake, LocalTime.NOON) })!!
        val delta = clockDifference(wake, LocalTime.NOON) - typical
        put(if (plannedWake != null) "Wake plan" else "Morning alarm", nearestFive(delta / 4).coerceIn(-15, 15))
    }
    if (signals.num("napMinutes")?.let { it in 30.0..180.0 } == true) put("Daytime nap", 5)
    if (signals.num("bedtimeMg")?.let { it >= 50 } == true) put("Caffeine estimate", 5)
    if (!evening) return@buildMap
    if (signals.enabled("bedtimeMode")) put("Bedtime mode", -5)
    if (signals.enabled("usageAccess")) {
        val interactive = (signals["interactive"] as? JsonPrimitive)?.booleanOrNull
        if (interactive == true && signals.num("screenOnMinutesLast2h")?.let { it in 60.0..120.0 } == true)
            put("Phone activity", 5)
        if (interactive == false && signals.num("lastInteractionMinutesAgo")?.let { it in 30.0..120.0 } == true)
            put("Phone inactivity", -5)
    }
    if (signals.num("lateWorkoutMinutes")?.let { it >= 20 } == true) put("Evening workout", 5)
    if (signals.enabled("lateMeal")) put("Evening meal", 5)
    val sleepiness = signals.num("sleepiness")?.takeIf { it in 1.0..5.0 }
    if (sleepiness != null) put("Sleepiness", nearestFive((3 - sleepiness) * 5))
    else if (signals.num("fatigue")?.let { it in 4.0..5.0 } == true) put("Fatigue", -5)
    if (signals.num("stress")?.let { it in 4.0..5.0 } == true) put("Stress", 5)
}

private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

internal fun bedtimeModel(input: JsonObject): JsonObject {
    val history = BedtimeHistory(input)
    val estimate = history.replay()
    val stage = input.str("stage") ?: "morning"
    val blendFactors = if (estimate.blend == null)
        listOf("Need 10 overnight sleeps in 28 days, including 3 in the past week")
        else listOf("Recent 7-day and 28-day bedtime medians")
    val wakeFactors = if (estimate.examples >= MIN_SIMILAR_MORNINGS)
        blendFactors + "Adjusted using ${estimate.examples} similar mornings" else blendFactors
    val adjustments = (input["signals"] as? JsonObject)?.let { signals ->
        estimate.wake?.let { history.contextAdjustments(signals, stage, it) }
    }.orEmpty()
    val context = estimate.wake?.takeIf { adjustments.isNotEmpty() }
        ?.plus(adjustments.values.sum().coerceIn(-45, 45))
    val contextFactors = adjustments.map { (name, change) ->
        when {
            change < 0 -> "$name suggests earlier"
            change > 0 -> "$name suggests later"
            else -> "$name matches usual timing"
        }
    }
    return buildJsonObject {
        put("date", history.today.toString())
        put("asOf", input.str("asOf"))
        put("stage", stage)
        put("zone", history.zone.id)
        put("version", 1)
        put("status", if (estimate.blend == null) "insufficient" else "estimated")
        put("historyNights", estimate.count)
        put("wakeExamples", estimate.examples)
        estimate.spread?.let { put("spreadMinutes", it) }
        input.time("goalBedtime")?.let { put("goalBedtime", it.hhmm()) }
        putJsonObject("candidates") {
            estimate.legacy?.let { put("legacy", clock(it)) }
            estimate.blend?.let { put("blend", clock(it)) }
            estimate.wake?.let { put("wake", clock(it)) }
            context?.let { put("context", clock(it)) }
        }
        put("factors", strings(blendFactors))
        putJsonObject("candidateFactors") {
            if (estimate.legacy != null) put("legacy", strings(listOf("14-day bedtime median")))
            if (estimate.blend != null) put("blend", strings(blendFactors))
            if (estimate.wake != null) put("wake", strings(wakeFactors))
            if (context != null) put("context", strings(wakeFactors + contextFactors))
        }
        put("signalsUsed", strings(adjustments.keys.toList()))
    }
}

internal fun bedtimeBacktest(input: JsonObject): JsonObject {
    val history = BedtimeHistory(input)
    val errors = listOf("legacy", "blend", "wake").associateWith { mutableListOf<Double>() }
    history.replay { outcome, prediction ->
        if (prediction.legacy != null && prediction.blend != null && prediction.wake != null) {
            errors.getValue("legacy").add(abs(outcome.bedtime - prediction.legacy))
            errors.getValue("blend").add(abs(outcome.bedtime - prediction.blend))
            errors.getValue("wake").add(abs(outcome.bedtime - prediction.wake))
        }
    }
    val count = errors.getValue("legacy").size
    return buildJsonObject {
        put("status", if (count > 0) "observed" else "insufficient")
        put("evaluatedNights", count)
        put("excludedNights", history.nights.size - count)
        put("thresholdMinutes", 30)
        putJsonObject("candidates") {
            for ((name, values) in errors) putJsonObject(name) {
                val hits = values.count { it <= 30 }
                put("hits", hits)
                put("evaluatedNights", count)
                put("within30Pct", if (count > 0) round2(hits * 100.0 / count) else null)
                put("maeMinutes", if (count > 0) round2(values.average()) else null)
            }
        }
    }
}
