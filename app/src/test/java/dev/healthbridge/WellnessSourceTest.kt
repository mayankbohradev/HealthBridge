package dev.healthbridge

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.records.*
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ReadRecordsResponse
import java.lang.reflect.Proxy
import java.time.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WellnessSourceTest {
    private val at=Instant.parse("2026-02-10T10:00:00Z")
    private val now=at.atZone(ZoneOffset.UTC)
    private fun command(name:String,raw:String="{}")=parseCall(name,Json.parseToJsonElement(raw).jsonObject,now) as Command.Wellness

    @Test fun pagesRetainTotalAndResumeExactly() {
        val data=List(501){ Sample(at.plusSeconds(it.toLong()),72.0,"Samsung Health") }
        val page=command("get_heart_rate_series","""{"offset":250}""").samplePage(data)
        assertEquals("501",page.str("count"))
        assertEquals("500",page.str("nextOffset"))
        assertEquals(250,page.objects("rows").size)
        assertEquals(data[250].json(),page.objects("rows").first())
        assertEquals(data[499].json(),page.objects("rows").last())
    }
    @Test fun primarySleepAndJoin() {
        val data=Json.parseToJsonElement("""{"records":[
            {"bedtime":"2026-02-10T09:00:00Z","wakeTime":"2026-02-10T09:30:00Z"},
            {"bedtime":"2026-02-09T23:00:00Z","wakeTime":"2026-02-10T07:00:00Z","durationMinutes":465,"stageMinutes":{}},
            {"bedtime":"2026-02-09T22:00:00Z","wakeTime":"2026-02-10T11:00:00Z"}
        ]}""").jsonObject
        val span=mainSleeps(data,command("get_nightly_vitals")).single()
        fun series(vararg samples:Sample)=SampleSet(samples.toList(),"available")
        val pulse=series(Sample(span.start,55.0,"Samsung Health"),Sample(span.end,100.0,"Samsung Health"),Sample(span.start.plusSeconds(1),61.0,"Samsung Health"))
        val row=nightRow(span,mapOf("bpm" to pulse,"hrv" to series(Sample(span.start,90.0,"other"),Sample(span.start,47.0,samsungOrigin))),false)
        assertFalse("stageMinutes" in row)
        assertEquals(465.0,row.num("minutes")!!,0.0)
        assertEquals(58.0,row.num("bpm")!!,0.0)
        assertEquals(47.0,row.num("hrvMs")!!,0.0)
        assertNull(row.num("restingBpm"))
        assertNull(nightRow(span,mapOf("bpm" to pulse),true).num("minutes"))
    }
    @Test fun manualDuplicatesDoNotCollapseTwoNutritionRecords() {
        val r=buildJsonObject {put("time",at.toString());put("mg",50.0);put("source","nutrition")}
        val manual=JsonObject(r+("source" to JsonPrimitive("manual")))
        assertEquals(listOf(r,r),mergeDoses(listOf(r,r),listOf(manual)))
        assertEquals(listOf(manual),mergeDoses(emptyList(),listOf(manual)))
    }
    @Test fun historicalObservationsDoNotLeakLaterEdits() {
        val check=command("log_daily_check_in","""{"date":"2026-02-10","daylight_minutes":10}""")
        val edit=command("log_daily_check_in","""{"date":"2026-02-10","daylight_minutes":20,"stress":2}""")
        val (first,_)=applyEntry(JsonObject(emptyMap()),check)
        val (latest,_)=applyEntry(first,edit.copy(at=at.plusSeconds(10)))
        val id="day/2026-02-10"
        assertNull(observation(latest,id,at.minusSeconds(1)))
        assertEquals("10",observation(latest,id,at)?.str("daylight_minutes"))
        assertNull(observation(latest,id,at)?.str("stress"))
        assertEquals("20",observation(latest,id,at.plusSeconds(11))?.str("daylight_minutes"))
        val start="2026-02-10T07:00:00Z"
        val (ratings,_)=applyEntry(latest,command("log_workout_rpe","""{"start":"2026-02-10T07:00:00Z","rpe":4}"""))
        assertNull(observation(ratings,"rpe/"+start,at.minusSeconds(1)))
        assertEquals(4.0,observation(ratings,"rpe/"+start,at)!!.num("rpe")!!,0.0)
    }
    @Test fun repeatedLogsAndPartialUpdates() {
        val dose=command("log_caffeine_event","""{"time":"2026-02-10T07:00:00Z","mg":100}""")
        val equivalent=command("log_caffeine_event","""{"time":"2026-02-10T08:00:00+01:00","mg":100.0}""")
        val (data,receipt)=applyEntry(JsonObject(emptyMap()),dose)
        assertEquals("true",receipt.str("saved"))
        val (updated,second)=applyEntry(data,equivalent)
        assertEquals(data,updated)
        assertEquals("true",second.str("unchanged"))
        val check=command("log_daily_check_in","""{"date":"2026-02-10","daylight_minutes":0,"fatigue":3}""")
        val (next,_)=applyEntry(updated,check)
        val patch=command("log_daily_check_in","""{"date":"2026-02-10","stress":2}""")
        val (_,result)=applyEntry(next,patch)
        assertEquals("0",result.getValue("entry").jsonObject.str("daylight_minutes"))
        assertEquals("3",result.getValue("entry").jsonObject.str("fatigue"))
    }
    @Test @Suppress("RestrictedApi")
    fun healthConnectGrantsPaginationAndMissingRecords() = runBlocking {
        val grants=mutableSetOf<String>()
        val permissions=object:PermissionController {
            override suspend fun getGrantedPermissions()=grants.toSet()
            override suspend fun revokeAllPermissions()=grants.clear()
        }
        var reads=0
        val meta=Metadata.manualEntry()
        val client=Proxy.newProxyInstance(javaClass.classLoader,arrayOf(HealthConnectClient::class.java)){_,method,args->
            when(method.name) {
                "getPermissionController" -> permissions
                "readRecords" -> {
                    reads++
                    val request=args[0] as ReadRecordsRequest<*>
                    val list:List<androidx.health.connect.client.records.Record> = when(request.recordType){
                        HeartRateVariabilityRmssdRecord::class -> listOf(HeartRateVariabilityRmssdRecord(at,null,42.0,meta))
                        RestingHeartRateRecord::class -> listOf(RestingHeartRateRecord(at,null,59,meta))
                        RespiratoryRateRecord::class -> listOf(RespiratoryRateRecord(at,null,16.0,meta))
                        else -> error("Unexpected record")
                    }
                    if(request.pageToken==null) ReadRecordsResponse(list.take(0),"next") else ReadRecordsResponse(list,null)
                }
                else -> error("Unexpected write or operation")
            }
        } as HealthConnectClient
        val manager=HealthConnectNutritionManager("test",{true}){client}
        assertEquals("CONNECT_PERMISSION",manager.vitals("hrv",at,at.plusSeconds(1)).state)
        assertEquals(0,reads)
        grants+=vitalPermissions.values
        for((key,n) in mapOf("hrv" to 42.0,"restingHeartRate" to 59.0,"respiratoryRate" to 16.0)){
            assertEquals("true",manager.status().str(key))
            assertEquals(n,manager.vitals(key,at,at.plusSeconds(1)).samples.single().value,0.0)
            assertEquals("no records",manager.vitals(key,at.minusSeconds(1),at).state)
        }
        assertEquals(12,reads)
    }
}
