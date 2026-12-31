package dev.healthbridge

import java.time.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class BedtimeModelTest {
    private val today = LocalDate.of(2026, 4, 1)
    private val utc = ZoneOffset.UTC
    private val at = today.atTime(12, 0).toInstant(utc)

    private fun row(start: String, end: String, duration: Int? = null) = buildJsonObject {
        put("bedtime", start)
        put("wakeTime", end)
        duration?.let { put("durationMinutes", it) }
    }

    private fun night(ago: Int, bedtime: String = "23:00", wake: String = "07:00"): JsonObject {
        val date = today.minusDays(ago.toLong())
        val clock = LocalTime.parse(bedtime)
        val start = if (clock.hour >= 12) date.minusDays(1) else date
        return buildJsonObject {
            put("date", date.toString())
            put("bedtime", start.atTime(clock).atOffset(utc).toString())
            put("wakeTime", date.atTime(LocalTime.parse(wake)).atOffset(utc).toString())
            put("minutes", Duration.between(start.atTime(clock), date.atTime(LocalTime.parse(wake))).toMinutes())
        }
    }

    private fun input(nights: List<JsonObject>, time: Instant = at, signals: JsonObject? = null) =
        buildJsonObject {
            put("asOf", time.toString())
            put("zone", "UTC")
            put("stage", "late_update")
            put("nights", JsonArray(nights))
            signals?.let { put("signals", it) }
        }

    @Test fun validSleepInsideAnIncompleteRecordSurvives() {
        val short = row("2026-03-31T23:00Z","2026-04-01T07:00Z",120)
        val real = row("2026-03-31T23:00Z","2026-04-01T06:00Z",420)
        assertEquals(420, classifiedSleeps(listOf(short,real),utc,at).single().num("minutes")!!.toInt())
    }

    @Test fun splitAcrossMidnightExcludesAwakeTimeAndNaps() {
        val first = row("2026-03-31T21:15Z", "2026-03-31T23:45Z", 140)
        val second = row("2026-04-01T00:15Z", "2026-04-01T07:15Z", 410)
        val nap = row("2026-03-31T16:15Z", "2026-03-31T21:10Z")
        val records = listOf(second, first, nap, second)
        val result = classifiedSleeps(records, utc, at).single()
        assertEquals("2026-04-01", result.str("date"))
        assertEquals(first.str("bedtime"), result.str("bedtime"))
        assertEquals(second.str("wakeTime"), result.str("wakeTime"))
        assertEquals(550.0, result.num("minutes"))
        assertEquals(2.0, result.num("parts"))
        assertEquals(listOf(result), classifiedSleeps(records.reversed(), utc, at))
    }

    @Test fun guardTruncatedFutureAndDaytimeSleep() {
        val invalid = listOf(
            row("2026-03-28T10:45Z", "2026-03-28T17:00Z"),
            row("2026-03-29T06:30Z", "2026-03-29T13:00Z"),
            row("2026-03-29T23:00Z", "2026-03-30T00:15Z"),
            row("2026-03-30T23:00Z", "2026-03-31T07:00Z", 550),
            row("2026-03-31T22:00Z", "2026-04-01T09:00Z"),
            row("invalid", "invalid")
        )
        assertTrue(classifiedSleeps(invalid, utc, today.atTime(8, 0).toInstant(utc)).isEmpty())
    }

    @Test fun classifyByLocalWakeDateAndUseElapsedMinutesAcrossDst() {
        val record = row("2026-03-07T23:00-05:00", "2026-03-08T07:00-04:00")
        val result = classifiedSleeps(listOf(record), ZoneId.of("America/New_York"), at).single()
        assertEquals(420.0, result.num("minutes"))
        assertEquals("2026-03-08", result.str("date"))
    }

    @Test fun morningFutureAndAgedHistoryCannotFillRecentCoverage() {
        val history = (1..2).map { night(it) } + (7..16).map { night(it) }
        val upcoming = night(0, wake = "09:00")
        val result = bedtimeModel(input(history + upcoming, today.atTime(8, 0).toInstant(utc)))
        assertEquals("insufficient", result.str("status"))
        assertEquals(12.0, result.num("historyNights"))
        assertTrue(result["candidates"]!!.jsonObject.isEmpty())
    }

    @Test fun midnightMedianAndLatePredictionKeepEveningDate() {
        val history = (0..13).map { night(it, if (it % 2 == 0) "23:50" else "00:10") }
        val result = bedtimeModel(input(history))
        assertEquals("00:00", result["candidates"]!!.jsonObject.str("legacy"))
        assertEquals("23:55", result["candidates"]!!.jsonObject.str("blend"))
        val late = bedtimeModel(input((0..13).map { night(it) }, today.atTime(23, 55).toInstant(utc)))
        assertEquals("2026-04-01", late.str("date"))
        assertEquals("late_update", late.str("stage"))
        assertEquals("23:00", late["candidates"]!!.jsonObject.str("wake"))
    }

    @Test fun wakeCorrectionUsesFiveEarlierSameSidePairsOnly() {
        fun result(earliest: String, delayed: String = "00:30", includeToday: Boolean = true): JsonObject {
            val history = (0..30).filter { includeToday || it > 0 }.map { ago ->
                val wake = when (ago) {
                    15 -> earliest
                    0, 3, 6, 9, 12 -> "06:30"
                    else -> "06:31"
                }
                night(ago, if (ago in listOf(2, 5, 8, 11, 14)) delayed else "23:00", wake)
            }
            return bedtimeModel(input(history))
        }
        val four = result("06:31")
        assertEquals(4.0, four.num("wakeExamples"))
        assertEquals("23:00", four["candidates"]!!.jsonObject.str("wake"))
        val five = result("06:30")
        assertEquals(5.0, five.num("wakeExamples"))
        assertEquals("23:30", five["candidates"]!!.jsonObject.str("wake"))
        assertEquals("23:20", result("06:30", "23:40")["candidates"]!!.jsonObject.str("wake"))
        assertEquals("23:00", result("06:30", includeToday = false)["candidates"]!!.jsonObject.str("wake"))
    }

    @Test fun scheduleRequiresTomorrowsWakeAndHonorsExplicitPlanFirst() {
        val history = (0..15).map { night(it) }
        fun predictions(alarm: String, wake: String? = null) = bedtimeModel(input(history, signals = buildJsonObject {
            put("nextAlarm", alarm)
            wake?.let { put("plannedWake", it) }
        }))["candidates"]!!.jsonObject
        assertNull(predictions("2026-04-01T15:00Z").str("context"))
        assertNull(predictions("2026-04-03T06:00Z").str("context"))
        assertEquals("22:45", predictions("2026-04-02T05:00Z").str("context"))
        assertEquals("23:10", predictions("2026-04-02T05:00Z", "07:40").str("context"))
    }

    @Test fun contextUsesOnlyCoarseCategoriesAndHasBoundedInfluence() {
        val history = (0..15).map { night(it) }
        val signals = buildJsonObject {
            put("plannedBedtime", "02:43")
            put("interactive", true)
            put("usageAccess", true)
            put("screenOnMinutesLast2h", 117)
            put("stress", 5)
            put("sleepiness", 1)
            put("lateMeal", true)
        }
        val result = bedtimeModel(input(history, signals = signals))
        assertEquals("23:45", result["candidates"]!!.jsonObject.str("context"))
        assertEquals("23:00", result["candidates"]!!.jsonObject.str("wake"))
        assertFalse(result.toString().contains("02:43"))
        assertFalse(result.toString().contains("117"))
        assertTrue(result["signalsUsed"]!!.jsonArray.contains(JsonPrimitive("Phone activity")))
        assertFalse(result["candidateFactors"]!!.jsonObject["wake"].toString().contains("Phone"))
    }

    @Test fun inactivityRequiresAccessAndMeasuredIdleTime() {
        val history = (0..15).map { night(it) }
        fun estimate(access: Boolean, idle: Int?) = bedtimeModel(input(history, signals = buildJsonObject {
            put("interactive", false)
            put("usageAccess", access)
            idle?.let { put("lastInteractionMinutesAgo", it) }
            put("fatigue", 4)
        }))["candidates"]!!.jsonObject.str("context")
        assertEquals("22:55", estimate(false, 50))
        assertEquals("22:55", estimate(true, null))
        assertEquals("22:50", estimate(true, 50))
    }

    @Test fun backtestCannotSeeTonightOrReuseTodaysSignals() {
        val history = (1..10).map { night(it) } + night(0, "00:15")
        val report = bedtimeBacktest(input(history))
        assertEquals(1.0, report.num("evaluatedNights"))
        val candidates = report["candidates"]!!.jsonObject
        assertEquals(setOf("legacy", "blend", "wake"), candidates.keys)
        for (candidate in candidates.values) {
            assertEquals(1.0, candidate.jsonObject.num("evaluatedNights"))
            assertEquals(0.0, candidate.jsonObject.num("hits"))
            assertEquals(75.0, candidate.jsonObject.num("maeMinutes"))
        }
        val changed = input(history.reversed() + night(-1), signals = buildJsonObject {
            put("plannedBedtime", "00:15")
            put("sleepiness", 1)
        })
        assertEquals(report, bedtimeBacktest(changed))
    }
}
