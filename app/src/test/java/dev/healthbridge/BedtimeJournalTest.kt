package dev.healthbridge

import java.time.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class BedtimeJournalTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2026,12,31)
    private fun at(d: LocalDate, hour: Int) = d.atTime(hour,0).atZone(zone)
    private fun sleep(d: LocalDate, hour: Int = 23, minute: Int = 0): JsonObject {
        val start = d.plusDays(if (hour < 12) 1 else 0).atTime(hour,minute).atZone(zone)
        val end = at(d.plusDays(1),7)
        val raw = buildJsonObject {
            put("bedtime",start.toOffsetDateTime().toString())
            put("wakeTime",end.toOffsetDateTime().toString())
            put("durationMinutes",Duration.between(start,end).toMinutes())
        }
        return classifiedSleeps(listOf(raw),zone,end.toInstant()).single()
    }
    private fun row(d: LocalDate = day, stage: String = "evening", prior: List<JsonObject> = emptyList()) =
        forecastRow(buildJsonObject {
            put("asOf",at(d,forecastHours.getValue(stage)).toInstant().toString())
            put("stage",stage)
            put("zone",zone.id)
            put("nights",JsonArray((1L..28).map { sleep(d.minusDays(it)) }))
            putJsonObject("signals") { put("plannedBedtime","00:00") }
        },prior)!!

    @Test fun scheduleHasNoBackfill() {
        assertNull(stageAt(at(day,7)))
        assertNull(stageAt(at(day,0)))
        forecastHours.forEach { (s,h) -> assertEquals(s,stageAt(at(day,h))) }
        assertEquals("night",stageAt(at(day,22).minusSeconds(1)))
        val r = row()
        val list = appendForecast(listOf(r),row())
        assertEquals(1,list.size)
        assertEquals(2,appendForecast(list,row(stage="night")).size)
        assertFalse("signals" in r)
        assertFalse("plannedBedtime" in r.toString())
    }
    @Test fun exactMinuteWakeAndMidnightAreOnNextDay() {
        val rows = listOf(row())
        val nights = listOf(sleep(day,0,0))
        assertEquals(rows,settleForecasts(rows,nights,at(day.plusDays(1),13)))
        val now = at(day.plusDays(1),14)
        val settled = settleForecasts(rows,nights,now)
        assertEquals(settled,settleForecasts(settled,listOf(sleep(day)),now))
        val p = prospective(settled,now)
        assertEquals("1",p.str("scored"))
        val s = p.objects("stages").first { it.str("stage")=="evening" }
        assertEquals("0",s.str("hits"))
        assertEquals("1",s.str("previewHits"))
        assertEquals(60.0,s.num("maeMinutes")!!,0.0)
        assertEquals("0",prospective(settled,now.minusMinutes(1)).str("scored"))
    }
    @Test fun missingSleepAndLateIssuesNeverScore() {
        val rows = listOf(row(stage="late_update"),row(stage="late"))
        val now = at(day.plusDays(1),15)
        val result = prospective(settleForecasts(rows,listOf(sleep(day)),now),now)
        assertEquals("1",result.str("excluded"))
        assertEquals("1",result.str("scored"))
        assertEquals("2",prospective(settleForecasts(rows,emptyList(),now),now).str("pending"))
        val later = now.plusDays(3)
        assertEquals("2",prospective(settleForecasts(rows,emptyList(),later),later).str("excluded"))
        val travel = now.withZoneSameInstant(ZoneId.of("Asia/Tokyo"))
        assertTrue(settleForecasts(rows,listOf(sleep(day)),travel).all { it.str("excluded")=="zone changed" })
    }
    @Test fun needsTwoImprovingBlocksAtSameTime() {
        val history = (1L..28).map {
            val d = day.minusDays(it)
            settleForecasts(listOf(row(d)),listOf(sleep(d,0)),at(d.plusDays(1),14)).single()
        }
        assertEquals("blend",row(prior=history.drop(1)).str("model"))
        assertEquals("personal",row(prior=history).str("model"))
        assertEquals("blend",row(stage="night",prior=history).str("model"))
        val ties = (15L..28).map {
            val d = day.minusDays(it)
            settleForecasts(listOf(row(d)),listOf(sleep(d)),at(d.plusDays(1),14)).single()
        }
        assertEquals("blend",row(prior=history.take(14)+ties).str("model"))
        assertEquals("23:30",row(prior=history.take(6)).str("personalizedBedtime"))
        assertEquals("23:45",row(prior=history.take(7)).str("personalizedBedtime"))
    }
    private fun comparison(rows: List<JsonObject>, nights: List<JsonObject>, time: ZonedDateTime) =
        dailyReportForecasts(rows,nights,time).getValue("previousEvening").jsonObject

    @Test fun reportsUseSameForecastEvenIfLaterEstimatesOrPlansDiffer() {
        val slots = listOf("evening","night","late","late_update").map { row(stage=it) }.reversed()
        val evening = dailyReportForecasts(slots, emptyList(), at(day,21).plusMinutes(30))
            .getValue("eveningReport").jsonObject
        val morning = at(day.plusDays(1),7)
        val actual = listOf(sleep(day,0,5))
        val result = comparison(slots,actual,morning)
        assertEquals("night",evening.str("stage"))
        assertEquals(evening.str("asOf"),result.str("asOf"))
        assertEquals("23:00",result.str("bedtime"))
        assertEquals("2027-01-01T00:05+05:30",result.str("actualAt"))
        assertEquals("provisional",result.str("status"))
        assertEquals(65.0,result.num("differenceMinutes")!!,0.0)
        assertEquals("false",result.str("within30"))
        assertEquals("0",prospective(slots,morning).str("scored"))
        assertFalse("candidates" in result || "inputHash" in result || "personalizedBedtime" in result)
    }

    @Test fun beforeWakeMissingAndLatePredictionsCannotCreateHits() {
        val r = row(stage="night")
        val morning = at(day.plusDays(1),7)
        val actual = listOf(sleep(day))
        assertEquals("pending",comparison(listOf(r),actual,morning.minusMinutes(1)).str("status"))
        assertEquals("pending",comparison(listOf(r),emptyList(),morning).str("status"))
        assertEquals("missing",comparison(listOf(row(stage="late")),actual,morning).str("status"))
        assertEquals("missing",comparison(listOf(r),actual,morning.withZoneSameInstant(ZoneId.of("UTC"))).str("status"))
        val early = comparison(listOf(r),listOf(sleep(day,20,40)),morning)
        assertEquals("excluded",early.str("status"))
        assertFalse("differenceMinutes" in early || "within30" in early)
    }

    @Test fun cutoffAndFallbackAndFinalScoresAreStable() {
        val earlier = row(stage="evening")
        val late = JsonObject(row(stage="night")+("asOf" to JsonPrimitive(at(day,21).plusMinutes(31).toInstant().toString())))
        val morning = at(day.plusDays(1),7)
        val actual = listOf(sleep(day,22,30))
        val rows = listOf(earlier,late)
        val first = comparison(rows,actual,morning)
        assertEquals("evening",first.str("stage"))
        assertEquals(-30.0,first.num("differenceMinutes")!!,0.0)
        assertEquals("true",first.str("within30"))
        val settled = settleForecasts(rows,actual,morning.plusHours(7))
        val result = comparison(settled,listOf(sleep(day,0,40)),morning.plusHours(8))
        assertEquals("scored",result.str("status"))
        assertEquals(first.str("actualAt"),result.str("actualAt"))
        assertEquals(first.str("differenceMinutes"),result.str("differenceMinutes"))
    }

    @Test fun crossingMidnightInEitherDirectionUsesFullInstants() {
        val forecast = JsonObject(row(stage="night")+buildJsonObject {
            put("bedtime","00:15")
            put("bedtimeAt","2027-01-01T00:15+05:30")
        })
        val morning = at(day.plusDays(1),7)
        val r = comparison(listOf(forecast),listOf(sleep(day,23,50)),morning)
        assertEquals(-25.0,r.num("differenceMinutes")!!,0.0)
        assertEquals("true",r.str("within30"))
        assertEquals("missing",comparison(listOf(forecast),listOf(sleep(day)),morning.plusDays(1)).str("status"))
    }
}
