package dev.healthbridge

import java.time.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CaffeineEngineTest {
    private val today = LocalDate.of(2025, 3, 31)
    private val at = today.atTime(12, 0).toInstant(ZoneOffset.UTC)
    private fun dose(t:Instant, mg:Int = 100, estimated:Boolean = false) = buildJsonObject {
        put("time", t.toString())
        put("mg", mg)
        if (estimated) {
            put("estimated", true)
            put("timeEstimated", true)
            put("lowMg", mg * 0.8)
            put("highMg", mg * 1.2)
        }
    }
    private fun night(daysAgo:Int, bed:String = "23:00", minutes:Int = 420):JsonObject {
        val date = today.minusDays(daysAgo.toLong())
        val time = LocalTime.parse(bed)
        val start = if (time.hour >= 12) date.minusDays(1) else date
        return buildJsonObject {
            put("date", date.toString())
            put("bedtime", start.atTime(time).atOffset(ZoneOffset.UTC).toString())
            put("wakeTime", date.atTime(7,0).atOffset(ZoneOffset.UTC).toString())
            put("minutes", minutes)
        }
    }
    private fun snapshot(events:List<JsonObject> = emptyList(), nights:List<JsonObject> = emptyList(),
        free:List<Int> = emptyList(), asOf:Instant = at, goal:String? = "23:00", zone:String = "UTC") =
        buildJsonObject {
            put("asOf", asOf.toString())
            put("zone", zone)
            putJsonObject("settings") { put("bedtime", goal); put("wakeTime", "07:00") }
            put("events", JsonArray(events))
            put("nights", JsonArray(nights))
            putJsonArray("caffeineFreeDates") { free.forEach { add(today.minusDays(it.toLong()).toString()) } }
        }
    private fun get(name:String, input:JsonObject, args:String = "{}") =
        caffeineInsights(name, input, Json.parseToJsonElement(args).jsonObject)

    @Test fun replayIsDeterministicWithKnownDoseAndUnknownTimeBounds() {
        val data = snapshot(listOf(dose(at.minusSeconds(18000), estimated = true), dose(at.plusSeconds(1)),
            dose(at.minusSeconds(172801))))
        val r = get("get_caffeine_remaining", data)
        assertEquals(r, get("get_caffeine_remaining", data))
        assertEquals(1.0, r.num("events48h")!!, 0.0)
        assertEquals(1.0, r.num("estimatedEvents")!!, 0.0)
        assertEquals(1.0, r.num("estimatedTimes")!!, 0.0)
        assertEquals(50.0, r.num("remainingMg")!!, 0.0)
        assertEquals(25.2, r.num("lowMg")!!, 0.01)
        assertEquals(77.81, r.num("highMg")!!, 0.01)
        assertEquals(10.88, r.num("bedtimeMg")!!, 0.01)
        val slow = get("get_caffeine_remaining", data, """{"half_life_hours":10}""")
        assertEquals(70.71, slow.num("remainingMg")!!, 0.01)
        assertTrue(slow.num("highMg")!! >= slow.num("remainingMg")!!)
    }

    @Test fun missingDataNeverBecomesZeroByDefault() {
        assertNull(get("get_caffeine_remaining", snapshot()).num("remainingMg"))
        assertNull(get("get_caffeine_remaining", snapshot(free = listOf(0,1))).num("remainingMg"))
        val days = snapshot(free = listOf(0,1,2))
        assertEquals(0.0, get("get_caffeine_remaining", days).num("remainingMg")!!, 0.0)
        val noGoal = snapshot(goal = null)
        assertNull(get("get_caffeine_window", noGoal).str("cutoff"))
        assertNull(get("simulate_caffeine_intake", noGoal, """{"mg":50}""").num("addedMg"))
    }

    @Test fun scenarioIsReadOnlyAndSeparatesUnknownIntake() {
        val data = snapshot()
        val args = """{"time":"2025-03-31T19:00+01:00","mg":100}"""
        val simulation = get("simulate_caffeine_intake", data, args)
        assertNull(simulation.num("beforeMg"))
        assertEquals(50.0, simulation.num("addedMg")!!, 0.0)
        assertEquals("false", simulation.str("saved"))
        assertNull(get("get_caffeine_remaining", data).num("remainingMg"))
        val both = get("simulate_caffeine_intake", snapshot(listOf(dose(at))), args)
        assertEquals(71.76, both.num("afterMg")!!, 0.01)
    }

    @Test fun timelineIncludesIntakeAndReportsProjectedPoints() {
        val data = snapshot(listOf(dose(at.minusSeconds(18000)), dose(at, 30)))
        val points = get("get_caffeine_timeline", data).objects("rows")
        assertEquals(80.0, points.single { it.str("time") == at.toString() }.num("mg")!!, 0.0)
        assertNull(points.first().num("mg"))
        assertEquals("true", points.last().str("projected"))
    }

    @Test fun simulationIncludesTheInstantOfBedtime() {
        val exact = get("simulate_caffeine_intake", snapshot(), """{"mg":100,"time":"2025-03-31T23:00:00Z"}""")
        assertEquals(100.0, exact.num("addedMg")!!, 0.0)
        assertEquals(today, OffsetDateTime.parse(exact.str("bedtimeAt")).toLocalDate())
        val next = get("simulate_caffeine_intake", snapshot(), """{"mg":100,"time":"2025-03-31T23:00:01Z"}""")
        assertEquals(today.plusDays(1), OffsetDateTime.parse(next.str("bedtimeAt")).toLocalDate())
    }

    @Test fun cutoffUsesDoseAndNeverMovesGoalLater() {
        fun estimate(bed:String) = snapshot(nights = (0..13).map { night(it, bed) })
        val late = get("get_caffeine_window", estimate("00:30"))
        assertEquals("14:00", late.str("cutoff"))
        assertNull(late.str("windowStart"))
        val early = get("get_caffeine_window", estimate("22:00"), """{"mg":200,"morning_delay_minutes":30}""")
        assertEquals("07:30", early.str("windowStart"))
        assertEquals("08:00", early.str("cutoff"))
        assertEquals("closed", early.str("status"))
        assertEquals("closed", get("get_caffeine_window", snapshot(asOf = at.plusSeconds(43000))).str("status"))
    }

    @Test fun localTimeAndDaylightChangesUseElapsedHours() {
        val local = snapshot(asOf = Instant.parse("2025-03-29T14:00:00Z"), goal = "04:00", zone = "Europe/London")
        val r = get("get_caffeine_window", local)
        assertEquals("18:00", r.str("cutoff"))
        assertEquals("04:00", r.str("bedtime"))
        val data = snapshot(nights = (0..13).map { night(it, if (it%2 == 0) "23:50" else "00:10") })
        val schedule = get("get_circadian_schedule", data)
        assertEquals("00:00", schedule.str("usualBedtime"))
        assertEquals(60.0, schedule.num("bedtimeDeviationMinutes")!!, 0.0)
    }

    @Test fun qualityExcludesConflictsAndKeepsEstimatesSeparate() {
        val r = get("get_caffeine_data_quality", snapshot(listOf(dose(at), dose(at.minusSeconds(86400),
            estimated = true)), free = listOf(0,2)))
        assertEquals(1.0, r.num("loggedDays")!!, 0.0)
        assertEquals(1.0, r.num("estimatedEvents")!!, 0.0)
        assertEquals(1.0, r.num("freeDays")!!, 0.0)
        assertEquals(1.0, r.num("conflictDays")!!, 0.0)
        assertEquals(25.0, r.num("unknownDays")!!, 0.0)
        assertEquals(7.14, r.num("coveragePct")!!, 0.0)
    }

    @Test fun sleepComparisonNeedsConfirmedFreeControls() {
        val events = (1..7).map { dose(at.minusSeconds(it * 86400L), estimated = true) }
        val nights = (0..14).map { night(it, minutes = if (it < 7) 390 else 420) }
        val partial = get("get_caffeine_sleep_analysis", snapshot(events, nights))
        assertNull(partial.num("sleepDeltaMinutes"))
        assertNull(partial.objects("rows").first().num("mg"))
        val complete = snapshot(events, nights, free = (8..14).toList())
        val sensitivity = get("get_caffeine_sensitivity", complete)
        assertEquals(7.0, sensitivity.num("estimatedNights")!!, 0.0)
        assertEquals(-30.0, sensitivity.num("sleepDeltaMinutes")!!, 0.0)
        assertEquals(0.0, get("get_caffeine_sleep_analysis", complete).objects("rows")[1].num("mg")!!, 0.0)
    }

    @Test fun afterMidnightDoseJoinsTheCorrectSleep() {
        val events = listOf(dose(at.minusSeconds(11*3600)), dose(at))
        val data = snapshot(events, listOf(night(1), night(0, "01:30")), free = listOf(1))
        val row = get("get_caffeine_sleep_analysis", data).objects("rows").last()
        assertEquals(100.0, row.num("mg")!!, 0.0)
        assertEquals(0.5, row.num("lastGapHours")!!, 0.0)
    }

    @Test fun walkForwardIgnoresFutureAndReportsRealMisses() {
        val history = (2..11).map { night(it, "23:50") } + night(1, "00:20")
        val r = get("get_prediction_accuracy", snapshot(nights = history + night(0, "00:21") + night(-1)))
        val partial = get("get_prediction_accuracy", snapshot(nights = history))
        assertEquals(partial.objects("rows").single(), r.objects("rows").first())
        assertEquals(2.0, r.num("evaluatedNights")!!, 0.0)
        assertEquals(50.0, r.num("within30Pct")!!, 0.0)
        assertEquals(0.0, r.num("baselineWithin30Pct")!!, 0.0)
        assertEquals(30.5, r.num("maeMinutes")!!, 0.0)
        assertEquals(JsonNull, r["caffeineAccuracyPct"])
    }

    @Test fun calendarGapsDoNotStretchBacktestHistory() {
        val data = snapshot(nights = (1..9).map { night(it) } + night(15) + night(0))
        val r = get("get_prediction_accuracy", data)
        assertNull(r.num("within30Pct"))
        assertNull(r.num("maeMinutes"))
        assertEquals("insufficient", r.str("status"))
    }
}
