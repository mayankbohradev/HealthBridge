package dev.healthbridge

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.response.ReadRecordsResponse
import java.lang.reflect.Proxy
import java.time.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class MealCaffeineTest {
    private val now = ZonedDateTime.parse("2026-04-04T14:00:00+05:30[Asia/Kolkata]")
    private val owner = "dev.healthbridge"
    private val base = buildJsonObject {
        put("meal_type","breakfast"); put("food_name","Oats and masala chai")
        put("calories",160); put("protein_g",5); put("carbs_g",24); put("fat_g",4)
    }
    private fun meal(fields: JsonObjectBuilder.() -> Unit = {}) =
        parseCall("log_nutrition", JsonObject(base + buildJsonObject(fields)), now) as Command.Log
    private val profile = buildJsonObject {
        put("name","Masala Chai"); put("mg",41); put("serving_ml",180); put("estimated",false)
    }

    @Test fun previewResolvesCaffeineWithoutAnInsert() {
        val preview = parseCall("get_meal_preview", base, now) as Command.Preview
        val fields = mealFields(preview.meal)
        assertEquals(50.0,fields.num("caffeine_mg")!!,0.001)
        assertEquals("true",fields.str("caffeine_estimated"))
        assertEquals("true",fields.str("time_estimated"))
        assertEquals(25.0,fields.num("caffeine_low_mg")!!,0.001)
        assertEquals(75.0,fields.num("caffeine_high_mg")!!,0.001)
        assertFalse("entry_id" in definitions.getValue("get_meal_preview").schema.properties.orEmpty())
    }

    @Test fun profilesRespectPortionOverridesAndZero() {
        val exact = resolveCaffeine(meal(),listOf(profile))!!
        assertEquals("Saved profile",exact.source)
        assertEquals(41.0,exact.mg,0.0)
        assertFalse(exact.estimated)
        val scaled = resolveCaffeine(meal { put("serving_ml",90);put("beverage_profile","masala chai") },listOf(profile))!!
        assertTrue(scaled.estimated)
        assertEquals(20.5,scaled.mg,0.0)
        val none = resolveCaffeine(meal { put("caffeine_mg",0); put("serving_ml",90) },listOf(profile))!!
        assertEquals(0.0,none.mg,0.0)
        assertFalse(none.estimated)
        val explicit = resolveCaffeine(meal { put("caffeine_mg",23.4); put("caffeine_estimated",true) },listOf(profile))!!
        assertEquals(23.4,explicit.mg,0.0)
        assertTrue(explicit.estimated)
        assertThrows(IllegalArgumentException::class.java) { resolveCaffeine(meal { put("beverage_profile","unknown") }) }
    }

    @Test fun profilePunctuationAndSpacesAreDifferentKeys() {
        val profiles = listOf(buildJsonObject { put("name","A B");put("mg",10) },
            buildJsonObject { put("name","A-B");put("mg",100) })
        for (order in listOf(profiles,profiles.reversed())) {
            fun lookup(food: String, requested: String? = null) = resolveCaffeine(meal {
                put("food_name",food)
                requested?.let { put("beverage_profile",it) }
            },order)
            assertEquals(100.0,lookup("Breakfast","a-B")!!.mg,0.0)
            assertEquals(10.0,lookup("Breakfast"," A    b ")!!.mg,0.0)
            assertEquals(100.0,lookup("A-B")!!.mg,0.0)
            assertEquals(10.0,lookup("A B")!!.mg,0.0)
            assertNull(lookup("A/B"))
            assertThrows(IllegalArgumentException::class.java) { lookup("Breakfast","A/B") }
        }
    }

    @Test fun twoClearlyQuantifiedDrinksShareOneMealDose() {
        fun pair(name: String) = resolveCaffeine(meal { put("food_name",name) })
        val both = pair("1 tea and 1 coffee")!!
        assertEquals(140.0,both.mg,0.0)
        assertTrue(both.estimated)
        assertEquals(145.0,pair("2 cups of tea + 100 ml coffee")!!.mg,0.0)
        assertNull(pair("Tea or coffee"))
        assertNull(pair("Two cups of tea and coffee"))
        assertNull(pair("1 coffee and 1 decaf tea"))
        assertEquals(70.0,resolveCaffeine(meal {
            put("food_name","1 tea and 1 coffee");put("caffeine_mg",70)
        })!!.mg,0.0)
    }

    @Test fun clockTimesAndFractionsDoNotInflateAmounts() {
        fun dose(name: String) = resolveCaffeine(meal { put("food_name",name) })
        for (name in listOf("0.5 cup of tea","1/2 cup of tea","½ cup tea","half cup of tea",
            "tea 0.5 cup",".5 cup tea","0,5 cup tea")) {
            assertEquals(name,25.0,dose(name)!!.mg,0.001)
        }
        assertEquals(75.0,dose("1 1/2 cups of tea")!!.mg,0.001)
        assertEquals(75.0,dose("1½ cups of tea")!!.mg,0.001)
        for (name in listOf("10:30 coffee","06:05 AM coffee","At 5 coffee","12:05:15 coffee")) {
            assertEquals(name,90.0,dose(name)!!.mg,0.001)
        }
        assertNull(dose("No 1/2 cup of tea"))
        assertNull(dose("Skipped 2 cups of coffee"))
        assertNull(dose("1/0 cup coffee"))
        assertNull(dose("30 coffee"))
    }

    @Test fun onlyRecognizedDrinksUseDefaults() {
        fun dose(name: String) = resolveCaffeine(meal { put("food_name",name) })
        for (name in listOf("Decaf coffee","Peppermint tea","Coffee cake","Oatmeal","No coffee","Tea and coffee","Steak","Steamed rice")) {
            assertNull(name,dose(name))
        }
        assertEquals(0.0,dose("Caffeine-free cola")!!.mg,0.0)
        assertEquals(100.0,dose("2 cups of tea")!!.mg,0.0)
        assertEquals(37.0,dose("Green tea")!!.mg,0.0)
        assertEquals(45.0,dose("Toast + 100 ml coffee")!!.mg,0.0)
        assertEquals(80.0,dose("Espresso")!!.mg,0.0)
        assertEquals(80.0,dose("250 ml energy drink")!!.mg,0.0)
        assertEquals(40.0,dose("Cola")!!.mg,0.0)
        assertEquals(80.0,dose("300 ml latte")!!.mg,0.0)
    }

    @Test fun ingredientsAreNotConsumptionAndDrinkAmountsStayLocal() {
        fun dose(name: String) = resolveCaffeine(meal { put("food_name",name) })
        assertEquals(50.0,dose("Chai, no sugar")!!.mg,0.0)
        assertEquals(90.0,dose("Coffee with no milk")!!.mg,0.0)
        assertEquals(90.0,dose("Coffee with 30 ml milk")!!.mg,0.0)
        assertEquals(50.0,dose("Oats, 200 ml water and chai")!!.mg,0.0)
        assertEquals(50.0,dose("अदरक चाय")!!.mg,0.0)
        assertEquals(100.0,dose("2 kulhads masala chai")!!.mg,0.0)
        assertEquals(100.0,dose("Adrak chai x2")!!.mg,0.0)
        assertEquals(100.0,dose("Two cups of milk tea")!!.mg,0.0)
        assertEquals(50.0,dose("2 cups of chai 110 ml each")!!.mg,0.0)
        assertEquals(90.0,dose("South Indian filter coffee")!!.mg,0.0)
        assertNull(dose("Toast without my morning coffee"))
        assertNull(dose("Herbal tea"))
        assertNull(dose("Tea time snacks"))
        assertNull(dose("Oats and coffee ice cream"))
        assertNull(dose("Tea bags"))
        assertNull(dose("Matcha latte"))
        val green = meal { put("food_name","green tea") }
        assertEquals(37.0,resolveCaffeine(green,listOf(buildJsonObject { put("name","tea");put("mg",88) }))!!.mg,0.0)
    }

    @Test fun rejectsInvalidDosesAndInvalidOrFutureLocalTimes() {
        for (invalid in listOf<JsonObjectBuilder.() -> Unit>(
            { put("caffeine_mg",-1) },{ put("caffeine_mg",5001) },{ put("caffeine_mg","0") },
            { put("caffeine_estimated",true) },{ put("serving_ml",0) },{ put("consumed_at","2026-04-02T11:30") },
            { put("consumed_at","2026-04-04T16:30:00Z") },
            { put("consumed_at","2026-04-03T23:59:00Z");put("date","2026-04-03") }
        )) assertThrows(IllegalArgumentException::class.java) { meal(invalid) }
        val at = meal { put("consumed_at","2026-04-03T23:59:00Z") }.drink.at!!
        assertEquals(LocalDate.of(2026,4,4),at.toLocalDate())
        assertEquals(LocalTime.of(5,29),at.toLocalTime())
    }

    private fun returned(row: NutritionRecord, pkg: String, id: String): NutritionRecord {
        val meta = Metadata::class.java.constructors.single { it.parameterCount == 7 }
            .newInstance(3,id,DataOrigin(pkg),row.startTime,row.metadata.clientRecordId,1L,null) as Metadata
        return NutritionRecord(startTime=row.startTime,endTime=row.endTime,startZoneOffset=row.startZoneOffset,
            endZoneOffset=row.endZoneOffset,metadata=meta,mealType=row.mealType,name=row.name,energy=row.energy,
            protein=row.protein,totalCarbohydrate=row.totalCarbohydrate,totalFat=row.totalFat,caffeine=row.caffeine)
    }

    @Test fun zeroCalorieMirrorsAndRepeatedIdsCountOnce() {
        val key = mealIdentity(meal(),now)
        val info = resolveCaffeine(meal())
        val row = nutritionRecord(now,"snack","Black tea",0.0,0.0,0.0,0.0,caffeineMg=info!!.mg,
            clientId=mealClientId(key,info,true))
        val own = returned(row,owner,"one")
        val mirror = returned(row,"other","mirror")
        val batch = uniqueFood(listOf(own,mirror,own),owner)
        assertEquals(2,batch.duplicates)
        assertEquals(info,batch.entries.single().caffeineInfo())
        val diary = batch.summary(now.toLocalDate(),now.toLocalDate(),now.zone,owner)
        assertEquals(50.0,diary.getValue("totals").jsonObject.num("caffeine_mg")!!,0.0)
        assertEquals("Drink estimate",diary.objects("meals").single().str("caffeine_source"))
    }

    @Test fun logRetryAndDeleteUseOneNativeRecord() = runBlocking {
        var count = 0
        val data = mutableListOf<NutritionRecord>()
        val grants = mutableSetOf<String>()
        val permissions = object : PermissionController {
            override suspend fun getGrantedPermissions() = grants.toSet()
            override suspend fun revokeAllPermissions() = grants.clear()
        }
        val client = Proxy.newProxyInstance(javaClass.classLoader,arrayOf(HealthConnectClient::class.java)) { _, method, args ->
            when (method.name) {
                "getPermissionController" -> permissions
                "insertRecords" -> {
                    val record = (args[0] as List<*>).single() as NutritionRecord
                    val id = "row-${++count}"
                    data.add(returned(record,owner,id))
                    InsertRecordsResponse(listOf(id))
                }
                "readRecords" -> {
                    val window = (args[0] as ReadRecordsRequest<*>).timeRangeFilter
                    ReadRecordsResponse(data.filter { it.startTime >= window.startTime!! && it.startTime < window.endTime!! },null)
                }
                "deleteRecords" -> { data.clear(); Unit }
                else -> error(method.name)
            }
        } as HealthConnectClient
        val manager = HealthConnectNutritionManager(owner,{true}) { client }
        grants += manager.permissions
        val request = meal { put("entry_id","opaque-id");put("consumed_at","2026-04-02T08:22:00+05:30") }
        val at = request.drink.at!!
        val info = resolveCaffeine(request,listOf(profile))!!
        val key = mealIdentity(request,at)
        suspend fun insert(dose: MealCaffeine) = manager.logNutrition(request.type,request.name,request.calories,request.protein,
            request.carbs,request.fat,null,dose=dose,consumedAt=at,identity=key,approximateTime=false)
        val read = manager.permissions.single { "READ_NUTRITION" in it }
        grants -= read
        val denied = runCatching { insert(info) }.exceptionOrNull()
        assertEquals("CONNECT_PERMISSION",(denied as BridgeFailure).code)
        assertEquals(0,count)
        grants += read
        assertEquals("row-1",insert(info).str("recordId"))
        val replay = insert(info)
        assertEquals("true",replay.str("alreadySaved"))
        assertEquals(1,count)
        val record = data.single()
        assertEquals(info,record.caffeineInfo())
        assertEquals(at.toInstant(),record.startTime)
        assertFalse(record.metadata.clientRecordId!!.contains("opaque-id"))
        assertEquals(41.0,replay.getValue("totals").jsonObject.num("caffeine_mg")!!,0.0)
        val conflict = runCatching { insert(info.copy(mg=90.0)) }.exceptionOrNull()
        assertEquals("MEAL_CONFLICT",(conflict as BridgeFailure).code)
        assertEquals(1,count)
        manager.deleteNutritionRecord("row-1")
        assertTrue(manager.records(at.toLocalDate(),at.zone).isEmpty())

        val late = at.withHour(23).withMinute(59)
        val early = late.plusMinutes(2)
        val automatic = info.copy(timeEstimated=true)
        suspend fun midnight(time: ZonedDateTime, dose: MealCaffeine) = manager.logNutrition(
            request.type,request.name,request.calories,request.protein,request.carbs,request.fat,null,
            dose=dose,consumedAt=time,identity=key,approximateTime=true)
        midnight(late,automatic)
        val retry = midnight(early,automatic)
        assertEquals("true",retry.str("alreadySaved"))
        assertEquals(late.toLocalDate().toString(),retry.str("date"))
        assertEquals(41.0,retry.getValue("totals").jsonObject.num("caffeine_mg")!!,0.0)
        val changed = automatic.copy(estimated=true,mg=55.0)
        val changedProfile = runCatching { midnight(early,changed) }.exceptionOrNull()
        assertEquals("MEAL_CONFLICT",(changedProfile as BridgeFailure).code)
        assertEquals(2,count)
        assertEquals(1,data.size)
    }
}
