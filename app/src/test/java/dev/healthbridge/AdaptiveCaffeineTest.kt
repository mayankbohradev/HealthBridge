package dev.healthbridge

import java.time.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AdaptiveCaffeineTest {
    private val day = LocalDate.parse("2025-01-04")
    private fun at(d: LocalDate,h: Int) = d.atTime(h,0).atZone(ZoneId.of("UTC"))
    private fun window(forecast: String? = "2025-01-05T00:30Z", dose: Int = 100, previous: Int? = null,
        goal: String? = "23:00", adjustment: Int = 0, issued: Int = 8, hour: Int = 12): JsonObject {
        val input = buildJsonObject {
            put("zone","UTC")
            put("asOf",at(day,hour).toInstant().toString())
            putJsonObject("settings") { put("bedtime",goal) }
            putJsonArray("events") {
                previous?.let { mg -> addJsonObject { put("time",at(day,10).toInstant().toString()); put("mg",mg) } }
            }
            putJsonObject("cutoffContext") {
                if (forecast != null) putJsonObject("forecast") {
                    put("bedtimeAt",forecast);put("asOf",at(day,issued).toInstant().toString())
                    put("date",day.toString());put("zone","UTC")
                }
                putJsonObject("learning") {
                    put("status",if (adjustment>0) "active" else "collecting")
                    put("adjustmentMinutes",adjustment)
                }
            }
        }
        return caffeineInsights("get_caffeine_window",input,buildJsonObject { put("mg",dose) })
    }

    @Test fun zeroDoseIsReadOnlyAndDateLabelsRespectLocalMidnight() {
        val args=buildJsonObject { put("mg",0) }
        val now=at(day,12)
        val query=wellnessCommand(definitions.getValue("get_caffeine_window"),args,now)
        assertEquals("0",query.args.str("mg"))
        for (tool in listOf("simulate_caffeine_intake","log_caffeine_event")) {
            val input=JsonObject(args + ("time" to JsonPrimitive(now.toInstant().toString())))
            assertTrue(runCatching { wellnessCommand(definitions.getValue(tool),input,now) }.isFailure)
        }
        assertNull(cutoffDateLabel(window(),day))
        assertNotNull(cutoffDateLabel(window(),day.plusDays(1)))
        assertNull(cutoffDateLabel(window(dose=0),day.plusDays(1)))
    }
    @Test fun threeTimesUseRealInstantsAndProtectTheGoal() {
        val r = window()
        val cutoffs = r.getValue("cutoffs").jsonObject
        assertEquals("14:00",cutoffs.getValue("goal").jsonObject.str("cutoff"))
        assertEquals("15:30",cutoffs.getValue("forecast").jsonObject.str("cutoff"))
        assertEquals("14:00",cutoffs.getValue("personalized").jsonObject.str("cutoff"))
        assertEquals("14:00",r.str("cutoff"))
        assertEquals("13:00",window("2025-01-04T22:00Z").str("cutoff"))
        assertEquals("09:00",window(dose=200).str("cutoff"))
        assertEquals("13:15",window(adjustment=45).str("cutoff"))
        assertEquals("closed",window(hour=23).str("status"))
    }

    @Test fun noFabricatedForecastOrIntake() {
        for (r in listOf(window(forecast=null), window(issued=16), window("2025-01-04T00:30Z"))) {
            assertNull(r.getValue("cutoffs").jsonObject.getValue("forecast").jsonObject.str("cutoff"))
            assertEquals("14:00",r.str("cutoff"))
            assertNull(r.num("carryAtBedtimeMg"))
        }
        assertEquals("15:30",window(goal=null).str("cutoff"))
        assertNull(window(null,goal=null).str("cutoff"))
        assertNull(window(dose=0).str("cutoff"))
    }

    @Test fun sumEarlierDosesAndHandleExhaustedWindow() {
        val r = window(previous=50)
        assertTrue(r.str("cutoff")!! < "14:00")
        assertTrue(r.num("carryAtBedtimeMg")!!>0)
        assertEquals("14:00",window(previous=50,dose=40).str("cutoff"))
        val closed = window(previous=300)
        assertEquals("closed",closed.str("status"))
        assertNull(closed.str("cutoff"))
        assertTrue(closed.getValue("noWindow").jsonPrimitive.boolean)
    }
}
