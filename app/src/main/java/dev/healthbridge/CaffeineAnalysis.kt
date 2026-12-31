package dev.healthbridge

import java.time.*
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

private const val GROUP_MINIMUM = 7
private const val HISTORY_MINIMUM = 10

private fun LocalTime.minutes() = toNanoOfDay()/60_000_000_000.0

// Express bedtimes around midnight so 23:50 and 00:10 have a median of 00:00.
internal fun clockDifference(a:LocalTime, b:LocalTime) =
    (a.minutes() - b.minutes() + 2160.0) % 1440.0 - 720.0

private fun List<CaffeineNight>.clockMedian(nearest:LocalTime, key:(CaffeineNight)->LocalTime) =
    median(map { clockDifference(key(it), nearest) })?.let { nearest.plusSeconds((it*60).roundToInt().toLong()) }

internal fun List<CaffeineNight>.usualBed() = clockMedian(LocalTime.MIDNIGHT) { it.bed.toLocalTime() }

internal fun JsonObjectBuilder.schedule(c:CaffeineContext) {
    val (weekend, weekday) = c.recent.partition { it.date.dayOfWeek.value >= DayOfWeek.SATURDAY.value }
    val dev = c.goal?.let { goal -> median(c.recent.map { abs(clockDifference(it.bed.toLocalTime(), goal)) }) }
    put("nightsUsed", c.recent.size)
    put("usualBedtime", c.recent.usualBed()?.hhmm())
    put("usualWakeTime", c.recent.clockMedian(LocalTime.NOON) { it.wake.toLocalTime() }?.hhmm())
    put("goalBedtime", c.goal?.hhmm())
    put("goalWakeTime", c.wakeGoal?.hhmm())
    put("windowStart", c.start?.toLocalTime()?.hhmm())
    put("bedtimeDeviationMinutes", dev?.let(::round2))
    put("weekdayBedtime", weekday.usualBed()?.hhmm())
    put("weekendBedtime", weekend.usualBed()?.hhmm())
    put("status", if (c.usual == null) "insufficient" else "estimated")
    put("note", "Sleep schedule over 14 days, grouped by wake date. The median is used for planning after 10 nights. Sleep times alone cannot measure circadian phase.")
    putJsonArray("rows") {
        c.recent.forEach {
            addJsonObject {
                put("date", it.date.toString())
                put("bedtime", it.bed.toLocalTime().hhmm())
                put("wakeTime", it.wake.toLocalTime().hhmm())
            }
        }
    }
}

internal fun JsonObjectBuilder.quality(c:CaffeineContext) {
    val days = c.args.num("days")?.toInt()?.coerceIn(1,28) ?: 28
    val since = c.day.minusDays(days-1L)
    val logged = c.byDay.keys.count { it >= since && it !in c.conflicts }
    val free = c.free.count { it >= since && it !in c.conflicts }
    val conflicts = c.conflicts.count { it >= since }
    val events = c.doses.filter { it.time.atZone(c.zone).toLocalDate() >= since }
    put("days", days)
    put("loggedDays", logged)
    put("freeDays", free)
    put("conflictDays", conflicts)
    put("unknownDays", days - logged - free - conflicts)
    put("totalEvents", events.size)
    put("pairedNights", c.pairings().count { it.night.date >= since && it.mg != null })
    put("estimatedEvents", events.count { it.estimated })
    put("estimatedTimes", events.count { it.timeEstimated })
    put("coveragePct", round2(100.0 * (logged + free) / days))
    put("status", when {
        conflicts > 0 -> "conflict"
        logged + free < days -> "incomplete"
        else -> "observed"
    })
    put("note", "Coverage counts a logged dose or explicit caffeine-free declaration per local day. Conflicts are excluded. Coverage cannot confirm that every drink was logged.")
}

private data class Pairing(val night:CaffeineNight, val mg:Double?, val lastGap:Double?,
    val estimated:Boolean, val reason:String)

private fun CaffeineContext.pairings():List<Pairing> {
    val previous = nights.associateBy { it.date }
    return nights.map { night ->
        val start = previous[night.date.minusDays(1)]?.wake
        val bed = night.bed
        fun unknown(reason:String) = Pairing(night, null, null, false, reason)
        if (start == null || start >= bed) return@map unknown("missing previous wake")
        if (night.minutes == null) return@map unknown("missing sleep duration")
        // Follow the waking period past midnight. Explicit free controls must cover
        // each calendar day that intersects it, including a post-midnight drink.
        val dates = setOf(start.toLocalDate(), bed.minusNanos(1).toLocalDate())
        if (dates.any { it in conflicts }) return@map unknown("conflicting logs")
        val intake = doses.filter { it.time >= start.toInstant() && it.time < bed.toInstant() }
        if (intake.isEmpty()) {
            if (dates.all { it in free }) return@map Pairing(night, 0.0, null, false, "confirmed free")
            return@map unknown("intake unknown")
        }
        val gap = Duration.between(intake.last().time, bed.toInstant()).toMillis() / 3600000.0
        Pairing(night, intake.sumOf { it.mg }, gap, intake.any { it.estimated || it.timeEstimated }, "logged")
    }
}

internal fun JsonObjectBuilder.associations(c:CaffeineContext, sensitivity:Boolean) {
    val pairs = c.pairings()
    val exposed = pairs.filter { it.mg != null && it.mg > 0.0 }
    val free = pairs.filter { it.mg == 0.0 }
    val ready = minOf(exposed.size, free.size) >= GROUP_MINIMUM
    val exposedMinutes = median(exposed.mapNotNull { it.night.minutes })
    val freeMinutes = median(free.mapNotNull { it.night.minutes })
    val delta = if (ready) round2(exposedMinutes!! - freeMinutes!!) else null
    put("minPerGroup", GROUP_MINIMUM)
    put("exposedNights", exposed.size)
    put("estimatedNights", exposed.count { it.estimated })
    put("freeNights", free.size)
    put("pairedNights", exposed.size + free.size)
    put("unknownNights", pairs.size - exposed.size - free.size)
    put("exposedSleepMinutes", exposedMinutes?.let(::round2))
    put("freeSleepMinutes", freeMinutes?.let(::round2))
    put("sleepDeltaMinutes", delta)
    put("status", if (ready) "observed" else "insufficient")
    put("sensitivity", if (ready) "Association only" else "Insufficient data")
    put("note", if (ready)
        "Median sleep after a logged dose minus median sleep after caffeine-free waking periods. Other factors may differ. This comparison cannot determine causality or your personal half-life."
        else "Requires 7 nights with a dose and 7 with explicit caffeine-free coverage from wake to bedtime. A blank day is unknown. No sensitivity estimate is available.")
    if (!sensitivity) putJsonArray("rows") {
        pairs.forEach { row ->
            addJsonObject {
                put("date", row.night.date.toString())
                put("minutes", row.night.minutes)
                put("mg", row.mg?.let(::round2))
                put("lastGapHours", row.lastGap?.let(::round2))
                put("estimated", row.estimated)
                put("intakeStatus", row.reason)
            }
        }
    }
}

private data class BedForecast(val night:CaffeineNight, val predicted:LocalTime, val prior:Int,
    val error:Double, val baselineError:Double?)

internal fun JsonObjectBuilder.prediction(c:CaffeineContext) {
    // Train a separate estimate for each held-out wake date. Never tune on a
    // target night or use its result to fill a gap in an earlier prediction.
    val results = c.nights.mapNotNull { target ->
        val history = c.nights.filter { it.date >= target.date.minusDays(14) &&
            it.date < target.date && it.wake < target.bed }
        if (history.size < HISTORY_MINIMUM) return@mapNotNull null
        val forecast = history.usualBed()!!
        val actual = target.bed.toLocalTime()
        BedForecast(target, forecast, history.size, abs(clockDifference(actual, forecast)),
            c.goal?.let { abs(clockDifference(actual, it)) })
    }
    val errors = results.map { it.error }
    val baseline = results.mapNotNull { it.baselineError }
    fun within(values:List<Double>) = if (values.isEmpty()) null else
        round2(100.0 * values.count { it <= 30.0 } / values.size)
    put("target", "bedtime")
    put("historyDays", 14)
    put("minHistoryNights", HISTORY_MINIMUM)
    put("thresholdMinutes", 30)
    put("evaluatedNights", results.size)
    put("excludedNights", c.nights.size - results.size)
    put("hits", errors.count { it <= 30.0 })
    put("within30Pct", within(errors))
    put("maeMinutes", errors.takeIf { it.isNotEmpty() }?.average()?.let(::round2))
    put("baselineBedtime", c.goal?.hhmm())
    put("baselineWithin30Pct", within(baseline))
    put("baselineMaeMinutes", baseline.takeIf { it.isNotEmpty() }?.average()?.let(::round2))
    put("caffeineAccuracyPct", JsonNull)
    put("status", if (results.isEmpty()) "insufficient" else "observed")
    put("note", "Bedtime only. Each forecast uses the median of at least 10 nights in the prior 14 calendar days. The baseline uses today's fixed goal. No reference measurements validate caffeine levels or effects.")
    putJsonArray("rows") {
        results.forEach { row ->
            addJsonObject {
                put("date", row.night.date.toString())
                put("predicted", row.predicted.hhmm())
                put("actual", row.night.bed.toLocalTime().hhmm())
                put("priorNights", row.prior)
                put("errorMinutes", round2(row.error))
                put("hit", row.error <= 30.0)
            }
        }
    }
}
