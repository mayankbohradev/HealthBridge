package dev.healthbridge

import java.time.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CaffeineLearningTest {
    private val today = LocalDate.of(2025,3,1)
    private fun samples(delay:Int=35, loss:Int=0, second:Int=delay, vary:Boolean=true) =
        (1..28).map { i ->
            val late = vary && i%2 == 0
            buildJsonObject {
                put("date",today.minusDays(i.toLong()).toString())
                put("late",late)
                put("estimated",i==4)
                put("delay",if (!late) 0 else if (i<=14) second else delay)
                put("minutes",if (late) 450-loss else 450)
            }
        }
    private fun learn(rows:List<JsonObject>) = caffeineLearning(rows,today)
    @Test fun sparseHistoryUsesAvailableScoredNightsAcrossNinetyDays() {
        val now = today.atTime(14,0).atZone(ZoneId.of("UTC"))
        fun saved(age:Long,scored:Boolean=true)=buildJsonObject {
            put("date",today.minusDays(age).toString());put("zone","UTC")
            if(scored)put("actual",now.minusDays(age-1).toInstant().toString())
        }
        val rows=listOf(saved(91),saved(71,false),saved(45),saved(2))
        assertEquals(today.minusDays(45),caffeineHistoryStart(rows,now))
        assertNull(caffeineHistoryStart(rows.take(2),now))
    }
    @Test fun previewBeforeTwoCompleteBlocksDoesNotMoveTheCutoff() {
        val data = samples()
        assertEquals("collecting",learn(data.take(6)).str("status"))
        assertEquals("preview",learn(data.take(7)).str("status"))
        assertEquals("30",learn(data.take(7)).str("previewMinutes"))
        assertEquals("0",learn(data.dropLast(1)+data.first()).str("adjustmentMinutes"))
        assertEquals("needs_variation",learn(samples(vary=false)).str("status"))
    }
    @Test fun repeatedEvidenceActivatesAndExpiresAutomatically() {
        val data = samples(second=75)
        assertEquals("active",learn(data).str("status"))
        assertEquals("1",learn(data).str("estimatedNights"))
        assertEquals("30",learn(data).str("adjustmentMinutes"))
        assertEquals("90",learn(samples(180)).str("adjustmentMinutes"))
        assertEquals("shorter_sleep",learn(samples(0,22)).str("pattern"))
        assertEquals("no_consistent_pattern",learn(samples(second=-35)).str("status"))
        assertEquals("0",caffeineLearning(data,today.plusDays(91)).str("adjustmentMinutes"))
    }
    @Test fun onlyProspectiveMatchedKnownPeriodsCountOnce() {
        val d=today.minusDays(1)
        val now=today.atTime(15,0).atZone(ZoneId.of("UTC"))
        val f=buildJsonObject {
            put("zone","UTC");put("date",d.toString());put("version",1)
            put("actual","2025-03-01T00:45Z");put("asOf","2025-02-28T08:00Z")
            put("settledAt","2025-03-01T14:00Z")
            putJsonObject("candidates"){put("blend","00:10")}
        }
        val nights=listOf(d,today).map {
            buildJsonObject {
                put("date",it.toString());put("wakeTime",it.toString()+"T08:00Z")
                put("bedtime",it.toString()+"T00:45Z");put("minutes",435)
            }
        }
        fun tea(time:String,unknown:Boolean=false)=buildJsonObject {
            put("time",time);put("mg",45);put("estimated",true);put("timeEstimated",unknown)
        }
        fun paired(drinks:List<JsonObject>,free:Set<String> = emptySet(),at:ZonedDateTime=now) =
            caffeineObservations(listOf(f,f),nights,drinks,free,d,at)
        val drink=listOf(tea("2025-02-28T15:10Z"))
        assertTrue(paired(emptyList()).isEmpty())
        assertTrue(paired(drink,setOf(d.toString())).isEmpty())
        assertTrue(paired(drink,at=now.minusHours(2)).isEmpty())
        assertTrue(paired(listOf(tea("2025-02-28T15:12Z",true))).isEmpty())
        assertTrue(paired(listOf(tea("2025-03-01T00:50Z"))).isEmpty())
        assertEquals("false",paired(emptyList(),setOf(d.toString(),today.toString())).single().str("late"))
        val item=paired(drink).single()
        assertEquals("true",item.str("late"))
        assertEquals("true",item.str("estimated"))
        assertEquals("35",item.str("delay"))
    }
}
