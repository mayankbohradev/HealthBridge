package dev.healthbridge

import java.time.*
import kotlin.math.*
import kotlinx.serialization.json.*

// Use the same waking period for all three times, including a goal after midnight.
internal fun caffeineDay(at: Instant, zone: ZoneId, wake: ZonedDateTime?): LocalDate {
    val date = at.atZone(zone).toLocalDate()
    val start = wake ?: date.atTime(6,0).atZone(zone)
    return if (at < start.toInstant()) date.minusDays(1) else date
}

private fun CaffeineContext.recordedForecast(date: LocalDate): ZonedDateTime? {
    val f = cutoffContext?.get("forecast") as? JsonObject ?: return null
    if (f.str("date") != date.toString() || f.str("zone") != zone.id) return null
    val issued = OffsetDateTime.parse(f.str("asOf")).toInstant()
    val bed = OffsetDateTime.parse(f.str("bedtimeAt")).atZoneSameInstant(zone)
    if (issued > at || issued.atZone(zone).toLocalDate() != date) return null
    return bed.takeIf { it >= date.atTime(12,0).atZone(zone) && it < date.plusDays(1).atTime(12,0).atZone(zone) }
}

internal fun JsonObjectBuilder.window(c: CaffeineContext) {
    val dose = c.args.num("mg") ?: 100.0
    val day = caffeineDay(c.at,c.zone,c.wake)
    val forecast = c.recordedForecast(day)
    val goal = c.goal?.let {
        val anchor = c.wake ?: c.day.atTime(6,0).atZone(c.zone)
        val start = if (c.at < anchor.toInstant()) anchor.minusDays(1) else anchor
        val target = day.atTime(it).atZone(c.zone)
        if (target < start) target.plusDays(1) else target
    }
    val bed = listOfNotNull(c.planningBed(),goal,forecast).minOrNull()
    val start = c.start?.let { if (day < c.day) it.minusDays(1) else it }
    val learning = (c.cutoffContext?.get("learning") as? JsonObject) ?: buildJsonObject {
        put("status","unavailable")
    }
    val buffer = if (learning.str("status") == "active")
        learning.num("adjustmentMinutes")?.toLong()?.coerceIn(0,90) ?: 0L else 0L
    val carry = bed?.let { c.residual(it.toInstant()) }
    // Reference residual is a planning assumption. It is never a measured or safe blood concentration.
    val reference = 100.0 * StrictMath.pow(2.0, -c.cutoffHours / c.halfLife)
    fun lead(capacity: Double): Long {
        val hours = c.halfLife * StrictMath.log(max(1.0,dose / capacity)) / StrictMath.log(2.0)
        return ceil(max(c.cutoffHours,hours)*60 - 1e-9).toLong()
    }
    val base = lead(reference)
    val room = reference - (carry?.mg ?: 0.0)
    val exhausted = bed != null && dose > 0 && room <= 1e-9
    val minutes = if (exhausted || dose == 0.0) null else lead(room) + buffer
    fun timeFor(target: ZonedDateTime?, duration: Long?): ZonedDateTime? =
        if (dose <= 0 || duration == null) null else target?.minusMinutes(duration)
    val personal = timeFor(bed,minutes)
    fun status(time: ZonedDateTime?, blocked: Boolean) = when {
        dose == 0.0 -> "caffeine_free"
        blocked -> "closed"
        time == null -> "unavailable"
        time.toInstant() <= c.at || (start != null && start >= time) -> "closed"
        start != null && start.toInstant() > c.at -> "before_window"
        else -> "estimated"
    }
    fun item(target: ZonedDateTime?, time: ZonedDateTime?, blocked: Boolean = false) = buildJsonObject {
        put("bedtime",target?.toLocalTime()?.hhmm())
        put("bedtimeAt",target?.toOffsetDateTime()?.toString())
        put("cutoff",time?.toLocalTime()?.hhmm())
        put("cutoffAt",time?.toOffsetDateTime()?.toString())
        put("status",status(time,blocked))
    }
    envelope(c,bed)
    putJsonObject("cutoffs") {
        put("goal",item(goal,timeFor(goal,base)))
        put("forecast",item(forecast,timeFor(forecast,base)))
        put("personalized",item(bed,personal,exhausted))
    }
    put("windowStart",start?.toLocalTime()?.hhmm())
    put("windowStartAt",start?.toOffsetDateTime()?.toString())
    put("cutoff",personal?.toLocalTime()?.hhmm())
    put("cutoffAt",personal?.toOffsetDateTime()?.toString())
    put("baselineCutoff",goal?.minusMinutes((60*c.cutoffHours).toLong())?.toLocalTime()?.hhmm())
    put("goalBedtime",c.goal?.hhmm())
    put("doseMg",dose)
    put("leadHours",minutes?.takeIf { dose > 0 }?.let { round2(it/60.0) })
    put("usualBedtime",c.usual?.hhmm())
    put("nightsUsed",c.recent.size)
    put("learning",learning)
    put("noWindow",exhausted)
    put("carryAtBedtimeMg",carry?.mg?.let(::round2))
    put("carryLowMg",carry?.low?.let(::round2))
    put("carryHighMg",carry?.high?.let(::round2))
    put("intakeStatus",when {
        c.sources.str("nutrition")?.let { it !in setOf("available","no records") } == true -> "partial"
        carry == null -> "unknown"
        c.active.any { it.estimated || it.timeEstimated } -> "estimated"
        else -> "logged"
    })
    if (forecast != null) put("forecastAsOf",c.cutoffContext?.get("forecast")?.jsonObject?.str("asOf"))
    put("status",status(personal,exhausted))
    put("note",when {
        dose == 0.0 -> "No cutoff for a serving with zero caffeine. Earlier intake still counts."
        bed == null -> "Set a bedtime or wait for eligible sleep history or a recorded forecast."
        exhausted -> "The estimated amount at bedtime already reaches the reference amount. No additional serving fits this model."
        else -> "One additional serving. The earliest bedtime applies. "+when {
            carry == null -> "Prior intake is unknown. This estimate uses timing alone."
            c.active.isEmpty() -> "No doses were logged in the confirmed period."
            else -> "Includes estimated carryover from recorded intake. Missing drinks can change the result."
        }
    }+" These estimates cannot establish a safe dose.")
}
