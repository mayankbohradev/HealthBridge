package dev.healthbridge

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.response.ReadRecordsResponse
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class NutritionFlowTest {
    private val grants = mutableSetOf<String>()
    private val permissions = object : PermissionController {
        override suspend fun getGrantedPermissions() = grants.toSet()
        override suspend fun revokeAllPermissions() = grants.clear()
    }
    private val date = LocalDate.now().minusDays(1)
    private var other = nutritionRecord(date.atTime(10, 0).atZone(ZoneId.systemDefault()),
        "breakfast", "Toast", 100.0, 3.0, 15.0, 2.0)
    private var saved: NutritionRecord? = null
    private var readCount = 0

    // Use real AndroidX request, response and record types. No Android service or user data.
    @Suppress("RestrictedApi")
    private val client = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(HealthConnectClient::class.java)) { _, method, args ->
        when (method.name) {
            "getPermissionController" -> permissions
            "insertRecords" -> {
                saved = (args[0] as List<*>).single() as NutritionRecord
                InsertRecordsResponse(listOf("inserted"))
            }
            "readRecords" -> {
                readCount++
                val request = args[0] as ReadRecordsRequest<*>
                assertEquals(NutritionRecord::class, request.recordType)
                val window = dayWindow(date, ZoneId.systemDefault())
                assertEquals(window.first, request.timeRangeFilter.startTime)
                assertEquals(window.second, request.timeRangeFilter.endTime)
                when (request.pageToken) {
                    null -> ReadRecordsResponse(listOf(other), "more")
                    "more" -> ReadRecordsResponse(listOfNotNull(saved), null)
                    else -> error("Unexpected page token")
                }
            }
            "deleteRecords" -> {
                assertEquals(NutritionRecord::class, args[0])
                assertEquals(listOf("inserted"), args[1])
                assertEquals(emptyList<String>(), args[2])
                saved = null
                Unit
            }
            else -> error("Unexpected call to ${method.name}")
        }
    } as HealthConnectClient

    private val manager = HealthConnectNutritionManager("dev.healthbridge", { true }) { client }

    @Test fun optionalMealFieldsReachThePreviewAndKeepZeroDistinctFromMissing() {
        val now=java.time.ZonedDateTime.now()
        val base=Json.parseToJsonElement("""{"meal_type":"snack","food_name":"Example","calories":100,"protein_g":4,"carbs_g":16,"fat_g":2}""").jsonObject
        val extra=JsonObject(base+mapOf("fiber_g" to JsonPrimitive(0),"sodium_mg" to JsonPrimitive(240.5)))
        val preview=parseCall("get_meal_preview",extra,now) as Command.Preview
        assertEquals(preview.meal,parseCall("log_nutrition",extra,now))
        assertEquals(0.0,mealFields(preview.meal).num("fiber_g")!!,0.0)
        assertEquals(240.5,mealFields(preview.meal).num("sodium_mg")!!,0.0)
        val original=mealFields(parseCall("log_nutrition",base,now) as Command.Log)
        for (k in listOf("fiber_g","sodium_mg")){
            assertFalse(k in original)
            for(v in listOf(JsonNull,JsonPrimitive(false),JsonPrimitive(""),JsonPrimitive("10"),JsonPrimitive(-1),JsonPrimitive(100001))){
                assertThrows(IllegalArgumentException::class.java){parseCall("log_nutrition",JsonObject(base+(k to v)),now)}
            }
        }
    }

    @Test fun mealRecordReadbackPreservesUnitsAndCoverageAcrossPages()= runBlocking {
        grants+=manager.permissions
        val receipt=manager.logNutrition("lunch","Example",150.0,3.0,30.0,0.0,date.toString(),fiberGrams=4.25,sodiumMg=380.0)
        assertEquals(4.25,saved!!.dietaryFiber!!.inGrams,0.0)
        assertEquals(0.38,saved!!.sodium!!.inGrams,1e-8)
        for(tool in listOf("get_meal_diary","get_daily_summary","get_weekly_summary","get_macro_trends")){
            val report=manager.intake(Command.Window(tool,date,date),trends=tool=="get_macro_trends")
            assertEquals(receipt["totals"],report["totals"])
            assertEquals(receipt["incomplete"],report["incomplete"])
            assertEquals(2.0,report.num("entryCount")!!,0.0)
            for((k,v) in mapOf("fiber_g" to 4.25,"sodium_mg" to 380.0)){
                assertEquals(v,report.getValue("totals").jsonObject.num(k)!!,1e-8)
                assertEquals("1",report.getValue("incomplete").jsonObject.str(k))
                report.objects("rows").forEach { assertEquals(v,it.num(k)!!,1e-8) }
            }
        }
    }

    @Test fun noReadingIsReportedAsUnknownWithZeroKnownEntries() = runBlocking {
        grants += manager.permissions
        val report=manager.getNutritionForDate(date.toString())
        for(key in listOf("fiber_g","sodium_mg")){
            assertEquals(JsonNull,report.getValue("totals").jsonObject[key])
            assertEquals("0",report.getValue("incomplete").jsonObject.str(key))
        }
    }

    @Test fun repeatedHealthConnectIdAcrossPagesIsOneServing() = runBlocking {
        grants += manager.permissions
        other=NutritionRecord(startTime=other.startTime,endTime=other.endTime,startZoneOffset=other.startZoneOffset,
            endZoneOffset=other.endZoneOffset,metadata=androidx.health.connect.client.records.metadata.Metadata.manualEntryWithId("same-id"),
            energy=other.energy, name="Toast")
        saved=other
        val diary=manager.getNutritionForDate(date.toString(),true)
        assertEquals(1,diary.objects("meals").size)
        assertEquals(100.0,diary.getValue("totals").jsonObject.num("calories")!!,0.0)
        val trends=manager.trends(Command.Window("get_macro_trends",date,date))
        assertEquals(1,trends.objects("rows").single().num("meals")!!.toInt())
        assertEquals(4,readCount)
    }

    @Test fun missingNutrientsStayUnknownInNewViews() {
        val row=NutritionRecord(startTime=other.startTime,endTime=other.endTime,startZoneOffset=other.startZoneOffset,
            endZoneOffset=other.endZoneOffset,metadata=other.metadata,energy=other.energy)
        assertEquals(JsonNull,totals(listOf(row),true)["protein_g"])
        assertEquals(0.0,totals(listOf(row)).getValue("protein_g").jsonPrimitive.double,0.0)
    }

    @Test fun getMealFiltersBeforeTotalsWithReadPermissionOnly() = runBlocking {
        grants += manager.permissions.single { it.contains("READ_NUTRITION") }
        saved=nutritionRecord(date.atTime(18,0).atZone(ZoneId.systemDefault()),
            "dinner","Rice",150.0,3.0,30.0,0.0)
        val original=saved
        val result=manager.getNutritionForDate(date.toString(),preserveGaps=true,mealType="dinner")
        assertEquals(2,readCount)
        assertEquals("dinner",result.getValue("mealType").jsonPrimitive.content)
        assertEquals("Rice",result.getValue("meals").jsonArray.single().jsonObject.getValue("food_name").jsonPrimitive.content)
        assertEquals(150.0,result.getValue("totals").jsonObject.getValue("calories").jsonPrimitive.double,0.0)
        assertTrue(manager.getNutritionForDate(date.toString(),true,"lunch").getValue("meals").jsonArray.isEmpty())
        assertSame(original,saved)
    }

    @Test fun diaryTrendMatchesPaginatedHealthConnect() = runBlocking {
        grants += manager.permissions
        manager.logNutrition("lunch", "Rice", 150.0, 3.0, 30.0, 0.0, date.toString())
        val day=manager.trends(Command.Window("get_macro_trends",date,date)).getValue("rows").jsonArray.single().jsonObject
        assertEquals(2,day.getValue("meals").jsonPrimitive.int)
        assertEquals(250.0,day.getValue("calories").jsonPrimitive.double,0.0)
        assertEquals(45.0,day.getValue("carbs_g").jsonPrimitive.double,0.0)
    }

    @Test fun logReadTwoPagesAndUndo() = runBlocking {
        grants += manager.permissions
        val receipt = manager.logNutrition("lunch", "Rice", 150.0, 3.0, 30.0, 0.0, date.toString())
        assertEquals(saved!!.startTime.atZone(ZoneId.systemDefault()).toLocalDate().toString(),receipt.getValue("date").jsonPrimitive.content)
        assertEquals("inserted", receipt.getValue("recordId").jsonPrimitive.content)
        assertEquals(250.0, receipt.getValue("totals").jsonObject.getValue("calories").jsonPrimitive.double, 0.0)
        assertEquals(12, saved!!.startTime.atZone(ZoneId.systemDefault()).hour)
        assertEquals(2, manager.getNutritionForDate(date.toString()).getValue("meals").jsonArray.size)
        manager.deleteNutritionRecord("inserted")
        assertEquals(1, manager.getNutritionForDate(date.toString()).getValue("meals").jsonArray.size)
        assertEquals(6, readCount)
    }

    @Test fun revokedAgentCannotInsertOrDeleteAfterPermissionLookup() = runBlocking {
        grants += manager.permissions
        val revoked = { throw BridgeFailure("REVOKED", "Access removed") }
        val denied = section {
            manager.logNutrition("lunch","Rice",150.0,3.0,30.0,0.0,date.toString(),revoked)
        }
        assertTrue("error" in denied)
        assertNull(saved)
        saved = other
        val refused = section { manager.deleteNutritionRecord("inserted",revoked) }
        assertTrue("error" in refused)
        assertSame(other,saved)
    }

    @Test fun deniedWriteAndWriteOnlyPermission() = runBlocking {
        val result = section { manager.logNutrition("snack", "Rice", 150.0, 3.0, 30.0, 0.0, null) }
        assertTrue("error" in result)
        assertNull(saved)
        grants += HealthPermission.getWritePermission(NutritionRecord::class)
        val receipt = manager.logNutrition("snack", "Rice", 150.0, 3.0, 30.0, 0.0, null)
        assertEquals(saved!!.startTime.atZone(ZoneId.systemDefault()).toLocalDate().toString(),receipt.getValue("date").jsonPrimitive.content)
        assertEquals("inserted", receipt.getValue("recordId").jsonPrimitive.content)
        assertTrue("totalsError" in receipt)
        assertEquals(0, readCount)
    }
}
