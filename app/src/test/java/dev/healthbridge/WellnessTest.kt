package dev.healthbridge

import java.time.*
import kotlinx.serialization.json.*
import org.junit.Test
import org.junit.Assert.*

class WellnessTest {
    private val now = ZonedDateTime.parse("2026-04-05T14:00:00+05:30")
    private fun json(raw:String) = Json.parseToJsonElement(raw).jsonObject
    private fun call(name:String, raw:String="{}")=parseCall(name,json(raw),now) as Command.Wellness
    private fun snapshot(raw:String="{}",args:String="{}"):JsonObject {
        val q=call("compute_wellness_report",args)
        return JsonObject(json(raw)+mapOf("asOf" to JsonPrimitive(now.toInstant().toString()),
            "zone" to JsonPrimitive(now.zone.id),"settings" to wellnessSettings(q,"23:00","05:30")))
    }
    @Test fun trainingSummaryDistinguishesRestFromGapsAndKeepsLoadsSeparate() {
        val rest=trainingSummary(emptyList())
        assertEquals("no_completed_sessions",rest.str("status"))
        assertNull(rest.num("zoneLoad"))
        val unrated=json("""{"minutes":12}""")
        val missing=trainingSummary(listOf(unrated))
        assertEquals("no_usable_pulse",missing.str("status"))
        assertNull(missing.num("zoneLoad"))
        assertEquals(0.0,missing.num("coveredMinutes")!!,0.0)
        val measured=json("""{"minutes":10,"coveredMinutes":10,"zoneLoad":19,"rpeLoad":0}""")
        assertEquals("covered",trainingSummary(listOf(measured)).str("status"))
        val partial=trainingSummary(listOf(measured,unrated))
        assertEquals("partial",partial.str("status"))
        assertEquals(19.0,partial.num("zoneLoad")!!,0.0)
        assertEquals(0.0,partial.num("rpeLoad")!!,0.0)
        assertEquals(22.0,partial.num("minutes")!!,0.0)
        assertEquals(10.0,partial.num("coveredMinutes")!!,0.0)
    }

    @Test fun roundedOverageCannotFillAnotherSessionGap() {
        val result=trainingSummary(listOf(json("""{"minutes":10,"coveredMinutes":10.01,"zoneLoad":14}"""),
            json("""{"minutes":10,"coveredMinutes":9.99,"zoneLoad":13}""")))
        assertEquals("partial",result.str("status"))
        assertEquals(19.99,result.num("coveredMinutes")!!,1e-8)
    }

    @Test fun schemaAndWriteBoundary() {
        assertEquals(29,wellnessTools.size)
        assertEquals(64,definitions.keys.count(::isReadTool))
        assertTrue(isReadTool("compute_wellness_report"))
        val ok=mapOf("log_daily_check_in" to """{"date":"2026-04-04","stress":3}""",
            "simulate_caffeine_intake" to """{"mg":90}""",
            "save_beverage_profile" to """{"name":"Test brew","mg":40}""",
            "log_caffeine_free_day" to """{"date":"2026-04-04"}""",
            "get_wellness_report" to """{"report_id":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}""",
            "log_caffeine_event" to """{"time":"2026-04-05T09:00:00+05:30","mg":100}""",
            "get_workout_time_series" to """{"start":"2026-04-05T08:00:00Z"}""",
            "log_workout_rpe" to """{"start":"2026-04-05T08:00:00Z","rpe":6}""")
        for (def in wellnessTools) {
            val q=call(def.name,ok[def.name]?:"{}")
            assertEquals(def.name.startsWith("log_") || def.name=="save_beverage_profile",!isReadTool(q.tool))
        }
        for ((tool,args) in listOf("get_hrv" to """{"days":0}""", "get_heart_rate_series" to """{"offset":-1}""",
            "log_caffeine_event" to """{"time":"2026-04-05T09:00:00Z","mg":100}""",
            "log_daily_check_in" to """{"date":"2026-04-04"}""","log_workout_rpe" to """{"start":"2026-04-05T07:00:00Z","rpe":11}""",
            "get_wellness_report" to """{"report_id":"../file"}""","compute_wellness_report" to """{"half_life_hours":0}""",
            "compute_wellness_report" to """{"zone_bpm":[120,115,145,160]}""",
            "get_wellness_snapshot" to """{"as_of":"2026-04-06T00:00:00Z"}"""))
            assertThrows(IllegalArgumentException::class.java){call(tool,args)}
    }
    @Test fun cutoffsAndRetention() {
        val s=snapshot("""{"events":[{"time":"2026-04-05T03:30:00Z","mg":100}]}""")
        val r=wellnessReport(s)
        assertEquals(50.0,r.num("remainingMg")!!,0.001)
        val times = r.getValue("caffeineWindow").jsonObject.getValue("cutoffs").jsonObject
        assertEquals("14:00",times.getValue("goal").jsonObject.str("cutoff"))
        // A second 100 mg dose would share the residual budget with the earlier one.
        assertEquals("09:00",r.str("cutoff"))
        assertEquals("22:00",r.str("opportunityBedtime"))
        assertEquals("13:00",r.str("opportunityCutoff"))
        assertEquals(390,r.num("goalWindowMinutes")!!.toInt())
        assertEquals(r,wellnessReport(JsonObject(s.toList().reversed().toMap())))
        assertNotEquals(r.str("reportId"),wellnessReport(snapshot()).str("reportId"))
        assertNotEquals(r.str("settingsRevision"),wellnessReport(snapshot(args="""{"half_life_hours":6}""")).str("settingsRevision"))
    }
    @Test fun reportKeepsConfirmedFreeDistinctFromUnknown() {
        val confirmed=snapshot("""{"caffeineFreeDates":["2026-04-03","2026-04-04","2026-04-05"]}""")
        assertEquals(0.0,wellnessReport(confirmed).num("remainingMg")!!,0.0)
        assertNull(wellnessReport(snapshot()).num("remainingMg"))
    }
    @Test fun gapsAndMidnight() {
        val blank=wellnessReport(snapshot())
        assertNull(blank.num("remainingMg"))
        assertNull(blank.num("shortfallMinutes"))
        assertEquals("insufficient",blank.str("recovery"))
        val r=wellnessReport(snapshot("""{"nights":[{"date":"2026-04-05","bedtime":"2026-04-05T00:05:00+05:30","wakeTime":"2026-04-05T06:30:00+05:30","minutes":360},{"date":"2026-04-03","minutes":480},{"date":"2026-03-22","minutes":10}]}"""))
        assertEquals(65.0,r.num("bedtimeDeviationMinutes")!!,0.001)
        assertEquals(60.0,r.num("wakeDeviationMinutes")!!,0.001)
        assertEquals(420.0,r.num("averageMinutes")!!,0.001)
        assertEquals(90.0,r.num("shortfallMinutes")!!,0.001)
        assertEquals(2,r.num("observedNights")!!.toInt())
    }
    @Test fun missingTrainingIsNotZeroSessions() {
        val missing=wellnessReport(snapshot("""{"sources":{"exercise":"SAMSUNG_PERMISSION"}}"""))
        assertNull(missing.num("sessions"))
        assertNull(missing.num("rpeLoadCount"))
        val empty=wellnessReport(snapshot("""{"sources":{"exercise":"no records"}}"""))
        assertEquals("0",empty.str("sessions"))
    }
    @Test fun comparableBaselineExcludesToday() {
        val nights=buildJsonArray {
            repeat(10){i->addJsonObject{
                put("date",now.toLocalDate().minusDays(i.toLong()).toString())
                put("hrvMs",if(i==0)50 else 40)
                put("restingBpm",if(i==0)57 else 55)
                put("hrvSource",if(i>7)"other" else "source")
                put("restingSource","source")
            }}
        }
        val r=wellnessReport(JsonObject(snapshot()+("nights" to nights)))
        assertEquals("provisional",r.str("recovery"))
        val h=r.getValue("hrvBaseline").jsonObject
        assertEquals(7,h.num("count")!!.toInt())
        assertEquals(10.0,h.num("delta")!!,0.001)
    }
    @Test fun zoneLoadIgnoresGapsAndSinglePoints() {
        val start=Instant.EPOCH
        val points=listOf(0L to 100,30L to 130,60L to 140,300L to 140)
            .map{start.plusSeconds(it.first) to it.second.toDouble()}
        val zones=listOf(110,130,150,170)
        assertNull(zoneLoad(points.take(1),zones).num("zoneLoad"))
        val result=zoneLoad(points.reversed(),zones)
        assertEquals(1.0,result.num("coveredMinutes")!!,0.001)
        assertEquals(2.0,result.num("zoneLoad")!!,0.001)
    }
}
