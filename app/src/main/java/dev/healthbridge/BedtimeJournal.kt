package dev.healthbridge

import java.time.*
import kotlin.math.*
import kotlinx.serialization.json.*

internal val forecastHours = linkedMapOf(
    "morning" to 8, "afternoon" to 14, "evening" to 18,
    "night" to 21, "late" to 22, "late_update" to 23
)
internal fun stageAt(now: ZonedDateTime) = forecastHours.keys.lastOrNull { forecastHours.getValue(it) <= now.hour }
private fun target(stage: String) = when (forecastHours.getValue(stage)) {
    8, 14 -> 50
    18, 21 -> 70
    else -> 90
}
internal const val forecastKey = "bedtime-history-v1"
private const val nightsToKeep = 180L
private const val block = 14
private const val preview = "personal"

private fun JsonObject.instant(key: String) = OffsetDateTime.parse(str(key)).toInstant()
private fun JsonObject.evening() = LocalDate.parse(str("date"))
private fun JsonObject.clockAt(clock: String): ZonedDateTime {
    val local = LocalTime.parse(clock)
    val day = if (local.hour < 12) evening().plusDays(1) else evening()
    return day.atTime(local).atZone(ZoneId.of(str("zone")))
}
internal fun JsonObject.forStage(now: ZonedDateTime, stage: String) =
    str("stage") == stage && str("zone") == now.zone.id && evening() == now.toLocalDate() &&
        instant("asOf") <= now.toInstant()

private fun JsonObject.scored() = "actual" in this
private fun JsonObject.pending() = !scored() && "excluded" !in this
private fun JsonObject.errorMinutes(which: String): Double {
    val candidate = getValue("candidates").jsonObject.str(which)!!
    return Duration.between(clockAt(candidate).toInstant(), instant("actual")).toMillis() / 60000.0
}

// Only settle once a full morning is available. A later sleep sync cannot rewrite a score.
internal fun settleForecasts(rows: List<JsonObject>, nights: List<JsonObject>, now: ZonedDateTime): List<JsonObject> {
    val outcomes = nights.associateBy { it.str("date") }
    return rows.filter { it.evening() >= now.toLocalDate().minusDays(nightsToKeep) }.map { row ->
        val wake = row.evening().plusDays(1)
        val local = now.withZoneSameInstant(ZoneId.of(row.str("zone")))
        if (!row.pending() || local.toLocalDateTime() < wake.atTime(14, 0)) return@map row
        val night = outcomes[wake.toString()]
        val reason = when {
            row.str("zone") != now.zone.id -> "zone changed"
            night == null && local.toLocalDate() < wake.plusDays(3) -> return@map row
            night == null -> "no qualifying sleep"
            night.instant("wakeTime") > now.toInstant() -> return@map row
            night.instant("bedtime") <= row.instant("asOf") -> "issued after sleep began"
            else -> null
        }
        JsonObject(row + buildJsonObject {
            put("settledAt", now.toInstant().toString())
            if (reason != null) put("excluded", reason) else put("actual", night!!.str("bedtime"))
        })
    }
}

private data class Performance(val n: Int, val hits: Int, val mae: Double?) {
    val percent get() = if (n > 0) round2(hits * 100.0 / n) else null
}
private fun performance(rows: List<JsonObject>, candidate: String? = null): Performance {
    val errors = rows.map { abs(it.errorMinutes(candidate ?: it.str("model")!!)) }
    return Performance(errors.size, errors.count { it <= 30.0 }, errors.takeIf { it.isNotEmpty() }?.average())
}

internal fun prospective(rows: List<JsonObject>, now: ZonedDateTime) = buildJsonObject {
    val recent = rows.filter { it.str("zone") == now.zone.id && it.instant("asOf") <= now.toInstant() &&
        it.evening() >= now.toLocalDate().minusDays(nightsToKeep) }.sortedBy { it.str("date") }
    val done = recent.filter { it.scored() && it.instant("settledAt") <= now.toInstant() }
    val skipped = recent.count { "excluded" in it && it.instant("settledAt") <= now.toInstant() }
    put("recorded", recent.size)
    put("scored", done.size)
    put("excluded", skipped)
    put("pending", recent.size - done.size - skipped)
    put("thresholdMinutes", 30)
    put("note", "The past 180 nights have a separate score for each time slot within 30 minutes. Several slots can refer to one night. Targets are goals.")
    putJsonArray("stages") {
        for (stage in forecastHours.keys) addJsonObject {
            val group = done.filter { it.str("stage") == stage }
            val last = recent.lastOrNull { it.str("stage") == stage }
            val primary = performance(group)
            val challenger = performance(group, preview)
            val baseline = performance(group, "blend")
            put("stage", stage)
            put("model", last?.str("model") ?: "blend")
            put("promoted", last?.str("model") == preview)
            put("targetPct", target(stage))
            put("evaluatedNights", group.size)
            put("hits", primary.hits)
            put("within30Pct", primary.percent)
            put("maeMinutes", primary.mae?.let(::round2))
            put("previewHits", challenger.hits)
            put("previewWithin30Pct", challenger.percent)
            put("previewMaeMinutes", challenger.mae?.let(::round2))
            put("baselineHits", baseline.hits)
            put("baselineWithin30Pct", baseline.percent)
            put("baselineMaeMinutes", baseline.mae?.let(::round2))
        }
    }
}

private fun champion(history: List<JsonObject>, scored: List<JsonObject>): String {
    val current = history.lastOrNull()?.str("model") ?: "blend"
    // Require two new, disjoint sets of observations since the last switch.
    val sample = scored.takeLastWhile { it.str("model") == current }.takeLast(2 * block)
    if (sample.size < 2 * block) return current
    val other = if (current == preview) "blend" else preview
    val wins = sample.chunked(block).all {
        val a = performance(it, current)
        val b = performance(it, other)
        b.hits > a.hits && b.mae!! <= a.mae!!
    }
    return if (wins) other else current
}

// Recency correction learns only from completed forecasts, never from backtest rows.
internal fun forecastRow(input: JsonObject, rows: List<JsonObject>): JsonObject? {
    val raw = bedtimeModel(input)
    if (raw.str("status") != "estimated") return null
    val stage = raw.str("stage")!!
    val prior = rows.filter { it.str("stage") == stage && it.str("zone") == raw.str("zone") &&
        it.str("version") == raw.str("version") && it.evening() < raw.evening() &&
        it.instant("asOf") < raw.instant("asOf") }.sortedBy { it.str("date") }
    val scored = prior.filter { it.scored() && it.instant("settledAt") < raw.instant("asOf") }
    val candidate = raw.getValue("candidates").jsonObject
    val origin = if ("context" in candidate) "context" else "wake"
    val correction = if (scored.size < 7) 0 else {
        val bias = median(scored.takeLast(28).map { it.errorMinutes(it.str("origin")!!) })!!
        (bias / 10).roundToInt().coerceIn(-6, 6) * 5
    }
    val personal = LocalTime.parse(candidate.str(origin)).plusMinutes(correction.toLong()).toString()
    val model = champion(prior, scored)
    val factors = raw.getValue("candidateFactors").jsonObject
    val reasons = factors.getValue(origin).jsonArray.toMutableList()
    if (correction != 0) reasons.add(JsonPrimitive("Adjusted for earlier forecast errors"))
    val selected = if (model == preview) personal else candidate.str(model)!!
    val predicted = raw.clockAt(selected)
    val spread = raw.num("spreadMinutes")?.roundToInt() ?: 60
    val radius = spread.coerceIn(30, 120).toLong()
    return buildJsonObject {
        for (key in listOf("date","zone","stage","asOf","version","status","historyNights","spreadMinutes","signalsUsed"))
            raw[key]?.let { put(key, it) }
        put("inputHash", inputHash(input))
        put("origin", origin)
        put("candidates", JsonObject(candidate + (preview to JsonPrimitive(personal))))
        put("model", model)
        put("targetPct", target(stage))
        put("bedtime", selected)
        put("bedtimeAt", predicted.toOffsetDateTime().toString())
        put("windowStart", predicted.minusMinutes(radius).toLocalTime().toString())
        put("windowEnd", predicted.plusMinutes(radius).toLocalTime().toString())
        put("confidence", if (scored.size < 14) "limited" else if (spread > 45) "low" else "moderate")
        put("factors", if (model == preview) JsonArray(reasons) else factors.getValue(model))
        put("personalizedBedtime", personal)
        put("personalizedAt", raw.clockAt(personal).toOffsetDateTime().toString())
        put("personalizedModel", if (correction == 0) origin else preview)
        put("personalizedFactors", JsonArray(reasons))
    }
}

internal fun appendForecast(rows: List<JsonObject>, row: JsonObject): List<JsonObject> {
    if (rows.any { it.str("date") == row.str("date") && it.str("stage") == row.str("stage") &&
            it.str("zone") == row.str("zone") }) return rows
    return rows + row
}

// Both reports use the same phone-local cutoff even if a task runs late.
// This read never settles the journal or substitutes a new prediction for a missed one.
internal fun dailyReportForecasts(
    rows: List<JsonObject>, nights: List<JsonObject>, now: ZonedDateTime
): JsonObject {
    val today = now.toLocalDate()
    val at = now.toInstant()
    fun report(day: LocalDate) = buildJsonObject {
        val cutoff = day.atTime(21,30).atZone(now.zone).toInstant()
        put("date",day.toString())
        put("cutoffAt",cutoff.atZone(now.zone).toOffsetDateTime().toString())
        val row = rows.asSequence().filter {
            it.str("zone") == now.zone.id && it.evening() == day &&
                it.instant("asOf") <= minOf(cutoff,at) &&
                it.instant("asOf").atZone(now.zone).toLocalDate() == day
        }.maxByOrNull { it.instant("asOf") }
        if (row == null) {
            put("status","missing")
            return@buildJsonObject
        }
        for (key in listOf("asOf","stage","bedtime","bedtimeAt","windowStart","windowEnd","confidence"))
            row[key]?.let { put(key,it) }
        if (day == today) {
            put("status","recorded")
            return@buildJsonObject
        }
        val settled = "settledAt" in row && row.instant("settledAt") <= at
        if (settled && "excluded" in row) {
            put("status","excluded")
            put("reason",row.str("excluded"))
            return@buildJsonObject
        }
        val actual = if (settled && row.scored()) row.instant("actual") else nights.firstOrNull {
            it.str("date") == today.toString() && it.instant("wakeTime") <= at
        }?.instant("bedtime")
        if (actual == null || actual > at) {
            put("status","pending")
            return@buildJsonObject
        }
        if (actual <= row.instant("asOf")) {
            put("status","excluded")
            put("reason","issued after sleep began")
            return@buildJsonObject
        }
        val delta = Duration.between(row.instant("bedtimeAt"),actual)
        put("status",if (settled) "scored" else "provisional")
        put("actualAt",actual.atZone(now.zone).toOffsetDateTime().toString())
        put("differenceMinutes",round2(delta.toMillis()/60000.0))
        put("within30",delta.abs() <= Duration.ofMinutes(30))
    }
    return buildJsonObject {
        put("eveningReport",report(today))
        put("previousEvening",report(today.minusDays(1)))
    }
}
