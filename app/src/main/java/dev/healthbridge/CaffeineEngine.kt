package dev.healthbridge

import java.time.*
import kotlin.math.*
import kotlinx.serialization.json.*

private const val CAFFEINE_VERSION = "caffeine-1.0.0"
private val horizon = Duration.ofHours(48)
private fun String?.instant() = this?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
private fun String?.clockTime() = this?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
internal fun LocalTime.hhmm() = toString().take(5)
private fun ZonedDateTime.clock() = toLocalTime().hhmm()
private fun JsonObject.flag(key:String) = (get(key) as? JsonPrimitive)?.booleanOrNull == true

internal data class CaffeineNight(val bed:ZonedDateTime, val wake:ZonedDateTime, val minutes:Double?) {
    val date:LocalDate = wake.toLocalDate()
}

internal data class CaffeineDose(val time:Instant, val mg:Double, val low:Double = mg,
    val high:Double = mg, val estimated:Boolean = false, val timeEstimated:Boolean = false)

internal class CaffeineContext(snapshot:JsonObject, val args:JsonObject) {
    val zone:ZoneId = ZoneId.of(snapshot.str("zone"))
    val at:Instant = Instant.parse(snapshot.str("asOf"))
    val day:LocalDate = at.atZone(zone).toLocalDate()
    val sources = snapshot["sources"] as? JsonObject ?: buildJsonObject {}
    private val settings = snapshot["settings"] as? JsonObject
    val goal = (args.str("bedtime") ?: settings?.str("bedtime")).clockTime()
    val wakeGoal = (args.str("wake_time") ?: settings?.str("wakeTime")).clockTime()
    val halfLife = args.num("half_life_hours") ?: settings?.num("halfLifeHours") ?: 5.0
    val cutoffHours = args.num("cutoff_hours") ?: settings?.num("cutoffHours") ?: 9.0
    val nights = snapshot.objects("nights").mapNotNull { r ->
        val bed = r.str("bedtime").instant() ?: return@mapNotNull null
        val wake = r.str("wakeTime").instant() ?: return@mapNotNull null
        if (wake > at || bed >= wake) return@mapNotNull null
        CaffeineNight(bed.atZone(zone), wake.atZone(zone), r.num("minutes")?.takeIf { it > 0 })
    }.sortedBy { it.wake }.distinctBy { it.date }
    val recent = nights.filter { it.date >= day.minusDays(13) }
    val usual = recent.takeIf { it.size >= 10 }?.usualBed()
    val doses = snapshot.objects("events").mapNotNull { r ->
        val time = r.str("time").instant() ?: return@mapNotNull null
        val mg = r.num("mg") ?: return@mapNotNull null
        if (time > at || mg <= 0) return@mapNotNull null
        CaffeineDose(time, mg, r.num("lowMg")?.takeIf { it in 0.0..mg } ?: mg,
            r.num("highMg")?.takeIf { it >= mg } ?: mg, r.flag("estimated"), r.flag("timeEstimated"))
    }.sortedWith(compareBy({ it.time }, { it.mg }, { it.low }, { it.high }))
    val free = (snapshot["caffeineFreeDates"] as? JsonArray).orEmpty().mapNotNull {
        runCatching { LocalDate.parse((it as? JsonPrimitive)?.contentOrNull) }.getOrNull()
    }.filter { it <= day }.toSet()
    val byDay = doses.groupBy { it.time.atZone(zone).toLocalDate() }
    val conflicts = byDay.keys.intersect(free)
    val active = doses.filter { it.time >= at.minus(horizon) }
    val observedWake = recent.lastOrNull { it.date == day }?.wake
    val wake = observedWake ?: wakeGoal?.let { day.atTime(it).atZone(zone) }
    val start = args.num("morning_delay_minutes")?.toLong()?.let { wake?.plusMinutes(it) }

    // Never extend a stated sleep goal because of a pattern of later nights.
    fun nextBed(after:Instant = at):ZonedDateTime? {
        val target = if (usual != null && (goal == null || clockDifference(usual, goal) < 0))
            usual else goal ?: return null
        val bed = after.atZone(zone).toLocalDate().atTime(target).atZone(zone)
        return if (bed.toInstant() < after) bed.plusDays(1) else bed
    }

    // A past cutoff stays closed through the night. Do not reopen tomorrow's
    // window immediately when the scheduled bedtime passes.
    fun planningBed():ZonedDateTime? {
        val next = nextBed() ?: return null
        val boundary = wake ?: day.atTime(6,0).atZone(zone)
        val period = if (at < boundary.toInstant()) boundary.minusDays(1) else boundary
        return if (next.minusDays(1) >= period) next.minusDays(1) else next
    }
}

internal fun caffeineInsights(tool:String, snapshot:JsonObject, args:JsonObject):JsonObject {
    val context = CaffeineContext(snapshot, args)
    return with(context) {
        buildJsonObject {
            put("algorithmVersion", CAFFEINE_VERSION)
            put("asOf", at.toString())
            put("timeZone", zone.id)
            put("nutritionSource", sources.str("nutrition"))
            put("sleepSource", sources.str("sleep"))
            when (tool) {
                "get_caffeine_window" -> window(this@with)
                "get_caffeine_remaining", "get_caffeine_timeline" -> remaining(this@with, tool.endsWith("timeline"))
                "simulate_caffeine_intake" -> simulate(this@with)
                "get_caffeine_sleep_analysis", "get_caffeine_sensitivity" -> associations(this@with, tool.endsWith("sensitivity"))
                "get_circadian_schedule" -> schedule(this@with)
                "get_caffeine_data_quality" -> quality(this@with)
                "get_prediction_accuracy" -> prediction(this@with)
                else -> error("Unknown caffeine tool")
            }
        }
    }
}

// A scenario envelope, not a statistical interval. Assumes instantaneous absorption.
private data class Residual(val mg:Double, val low:Double, val high:Double)

private fun CaffeineContext.residual(whenAt:Instant, scenario:CaffeineDose? = null):Residual? {
    val from = whenAt.minus(horizon)
    val relevant = if (scenario == null) doses.filter { it.time in from..whenAt } else listOf(scenario)
    if (relevant.isEmpty()) {
        if (sources.str("nutrition")?.let { it!="available" && it!="no records" }==true) return null
        // All touched days must be explicit negatives. A missing log is unknown.
        var date = from.atZone(zone).toLocalDate()
        val end = minOf(at, whenAt).atZone(zone).toLocalDate()
        while (date <= end) {
            if (date !in free || date in conflicts) return null
            date = date.plusDays(1)
        }
    }
    fun sum(hours:Double, amount:(CaffeineDose)->Double) = relevant.sumOf {
        val elapsed = Duration.between(it.time, whenAt).toMillis()/3600000.0
        amount(it) * StrictMath.pow(2.0, -elapsed/hours)
    }
    return Residual(sum(halfLife) { it.mg }, sum(minOf(3.0, halfLife)) { it.low },
        sum(maxOf(8.0, halfLife)) { it.high })
}

private fun JsonObjectBuilder.envelope(c:CaffeineContext, bed:ZonedDateTime?) {
    put("halfLifeHours", c.halfLife)
    put("fastHalfLifeHours", minOf(3.0, c.halfLife))
    put("slowHalfLifeHours", maxOf(8.0, c.halfLife))
    put("bedtime", bed?.clock())
    put("bedtimeAt", bed?.toOffsetDateTime()?.toString())
    put("events48h", c.active.size)
    put("estimatedEvents", c.active.count { it.estimated })
    put("estimatedTimes", c.active.count { it.timeEstimated })
    put("conflictDays", c.conflicts.size)
}

private fun JsonObjectBuilder.remaining(c:CaffeineContext, timeline:Boolean) {
    val bed = c.nextBed()
    val now = c.residual(c.at)
    val later = bed?.let { c.residual(it.toInstant()) }
    envelope(c, bed)
    put("remainingMg", now?.mg?.let(::round2))
    put("lowMg", now?.low?.let(::round2))
    put("highMg", now?.high?.let(::round2))
    put("bedtimeMg", later?.mg?.let(::round2))
    put("bedtimeLowMg", later?.low?.let(::round2))
    put("bedtimeHighMg", later?.high?.let(::round2))
    put("status", if (now == null) "insufficient" else "estimated")
    put("note", if (now == null) "No doses in 48 hours. Missing logs leave intake unknown."
        else "Logged doses only. Each point uses the prior 48 hours and assumes no more intake. The range varies dose and half-life, holding logged times fixed. This is not a measured blood level.")
    if (timeline) putJsonArray("rows") {
        val end = bed?.toInstant() ?: c.at.plus(Duration.ofHours(12))
        val times = (-24L..25L).map { c.at.plus(Duration.ofHours(it)) }.filter { it <= end } +
            c.active.takeLast(48).map { it.time } + end
        for (t in times.distinct().sorted()) {
            val value = c.residual(t)
            addJsonObject {
                put("time", t.toString())
                put("mg", value?.mg?.let(::round2))
                put("lowMg", value?.low?.let(::round2))
                put("highMg", value?.high?.let(::round2))
                put("projected", t > c.at)
            }
        }
    }
}

private fun JsonObjectBuilder.simulate(c:CaffeineContext) {
    val mg = requireNotNull(c.args.num("mg"))
    val time = c.args.str("time")?.let { OffsetDateTime.parse(it).toInstant() } ?: c.at
    require(mg > 0 && time in c.at..c.at.plus(Duration.ofHours(24)))
    val bed = c.nextBed(maxOf(time, c.at))
    val before = bed?.let { c.residual(it.toInstant()) }
    val added = bed?.let { c.residual(it.toInstant(), CaffeineDose(time, mg)) }
    envelope(c, bed)
    put("saved", false)
    put("doseMg", mg)
    put("time", time.toString())
    put("beforeMg", before?.mg?.let(::round2))
    put("addedMg", added?.mg?.let(::round2))
    put("addedLowMg", added?.low?.let(::round2))
    put("addedHighMg", added?.high?.let(::round2))
    put("afterMg", added?.let { round2(it.mg + (before?.mg ?: 0.0)) })
    put("status", if (bed == null) "insufficient" else "simulated")
    put("note", when {
        bed == null -> "Set a bedtime to simulate this dose. Nothing was logged."
        before == null -> "The result covers the simulated dose only. Previous intake is unknown. Nothing was logged."
        else -> "The estimate includes logged doses and one extra dose at the next planned bedtime after intake. Nothing was logged."
    })
}

private fun JsonObjectBuilder.window(c:CaffeineContext) {
    val bed = c.planningBed()
    val dose = c.args.num("mg") ?: 100.0
    // Engineering heuristic. Preserve the configured lead for smaller doses. Larger ones
    // get enough extra time to match the modeled residual of the 100 mg reference.
    val additional = c.halfLife * StrictMath.log(maxOf(1.0, dose/100.0)) / StrictMath.log(2.0)
    val leadMinutes = ceil(60 * (c.cutoffHours + additional)).toLong()
    val cutoff = bed?.minusMinutes(leadMinutes)
    val open = c.start?.let { if (bed != null && c.wake!! >= bed) it.minusDays(1) else it }
    envelope(c, bed)
    put("windowStart", open?.clock())
    put("windowStartAt", open?.toOffsetDateTime()?.toString())
    put("cutoff", cutoff?.clock())
    put("cutoffAt", cutoff?.toOffsetDateTime()?.toString())
    put("baselineCutoff", c.goal?.minusMinutes((60*c.cutoffHours).toLong())?.hhmm())
    put("goalBedtime", c.goal?.hhmm())
    put("doseMg", dose)
    put("leadHours", round2(leadMinutes/60.0))
    put("usualBedtime", c.usual?.hhmm())
    put("nightsUsed", c.recent.size)
    put("status", when {
        cutoff == null -> "insufficient"
        cutoff.toInstant() <= c.at || (open != null && open >= cutoff) -> "closed"
        open != null && open.toInstant() > c.at -> "before_window"
        else -> "estimated"
    })
    put("note", if (bed == null) "Set a bedtime or record at least 10 nights in 14 days."
        else "Single-dose planning estimate. The earlier of your goal and usual bedtime applies. Each doubling above 100 mg adds one half-life. This cannot establish a safe dose or predict sleep quality.")
}
