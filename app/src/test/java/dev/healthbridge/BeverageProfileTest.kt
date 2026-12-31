package dev.healthbridge

import java.time.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class BeverageProfileTest {
    private val now=ZonedDateTime.parse("2026-03-12T12:30:00+05:30")
    private val empty=JsonObject(emptyMap())
    private fun call(tool:String,args:String)=parseCall(tool,Json.parseToJsonElement(args).jsonObject,now) as Command.Wellness

    @Test fun profileHasRevisionsAndAnExplicitApprovalBoundary() {
        val first=call("save_beverage_profile","""{"name":" My   chai ","mg":36,"serving_ml":150}""")
        assertFalse(isReadTool(first.tool))
        assertTrue(first.details().contains("estimated"))
        val (log,receipt)=applyEntry(empty,first)
        val profile=beverageProfiles(log).single()
        assertEquals(profile,receipt["profile"])
        assertEquals("My chai",profile.str("name"))
        assertEquals("true",profile.str("estimated"))
        assertEquals("true",applyEntry(log,first).second.str("unchanged"))
        val second=call(first.tool,"""{"name":"my CHAI","mg":28,"estimated":false}""").copy(at=first.at.plusSeconds(1))
        val next=applyEntry(log,second).first
        assertEquals(profile,observation(next,"beverage/my chai",first.at))
        assertEquals(28.0,beverageProfiles(next).single().num("mg")!!,0.0)
        assertTrue(isReadTool("get_beverage_profiles"))
    }

    @Test fun freeDayRequiresPositiveConfirmationAndCanBeCorrected() {
        val q=call("log_caffeine_free_day","""{"date":"2026-03-11"}""")
        assertFalse(isReadTool(q.tool))
        assertThrows(BridgeFailure::class.java){validateFreeDay(listOf(empty),"available")}
        assertThrows(BridgeFailure::class.java){validateFreeDay(emptyList(),"MISSING_PERMISSION")}
        validateFreeDay(emptyList(),"no records")
        val (log,receipt)=applyEntry(empty,q)
        val next=q.copy(at=q.at.plusSeconds(1),args=JsonObject(q.args+("clear" to JsonPrimitive(true))))
        assertEquals("true",receipt.str("caffeineFree"))
        val corrected=applyEntry(log,next).first
        assertEquals(listOf("2026-03-11"),caffeineFreeDates(corrected,q))
        assertEquals(emptyList<String>(),caffeineFreeDates(corrected,next))
    }

    @Test fun partialDayIsNeverUsedAsACompletedControl() {
        val q=call("log_caffeine_free_day","""{"date":"2026-03-12"}""")
        val (logs,receipt)=applyEntry(empty,q)
        assertEquals("true",receipt.str("provisional"))
        assertEquals(listOf("2026-03-12"),caffeineFreeDates(logs,q))
        assertTrue(caffeineFreeDates(logs,q,includeProvisional=false).isEmpty())
        val tomorrow=q.copy(at=q.at.plusSeconds(86400))
        assertTrue(caffeineFreeDates(logs,tomorrow).isEmpty())
        assertEquals(1,caffeineFreeDates(applyEntry(logs,tomorrow).first,tomorrow).size)
    }

    @Test fun invalidOrAmbiguousProfileAndSimulationInputsFailClosed() {
        for((tool,args) in listOf(
            "save_beverage_profile" to """{"name":"  ","mg":30}""",
            "save_beverage_profile" to """{"name":"tea","mg":30,"estimated":"false"}""",
            "save_beverage_profile" to """{"name":"tea","mg":30,"serving_ml":0}""",
            "log_caffeine_free_day" to """{"date":"2026-03-13"}""",
            "log_caffeine_event" to """{"time":"2026-03-12T09:00:00Z","mg":30}""",
            "simulate_caffeine_intake" to """{"time":"2026-03-13T07:00:01Z","mg":30}""",
            "get_caffeine_window" to """{"morning_delay_minutes":-1}""",
            "get_beverage_profiles" to """{"name":"extra"}"""
        ))assertThrows(IllegalArgumentException::class.java){call(tool,args)}
        val sim=call("simulate_caffeine_intake","""{"time":"2026-03-13T07:00:00Z","mg":30}""")
        assertTrue(isReadTool(sim.tool))
        val accuracy=call("get_prediction_accuracy","{}")
        assertEquals(accuracy.last.minusDays(89),accuracy.first)
    }
}
