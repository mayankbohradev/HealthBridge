package dev.healthbridge

import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.metadata.*
import androidx.health.connect.client.units.*
import java.time.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class NutritionSummaryTest {
    private val zone=ZoneId.of("Asia/Kolkata")
    private val day=LocalDate.of(2026,5,10)
    private val start=day.atStartOfDay(zone).toInstant()
    private val owner="dev.healthbridge"
    // Test fixture with provider-populated IDs, as returned by a real paged read.
    private fun meal(id:String,origin:String=owner,time:Instant=start,kcal:Double=110.0,name:String="Egg",
                     protein:Double?=8.0,sodium:Double?=null,client:String?=null,version:Long=0):NutritionRecord {
        val meta=Metadata::class.java.constructors.single{it.parameterCount==7}
            .newInstance(3,id,DataOrigin(origin),time,client,version,null) as Metadata
        return NutritionRecord(startTime=time,endTime=time.plusSeconds(1),startZoneOffset=null,endZoneOffset=null,
            metadata=meta,name=name,mealType=1,energy=Energy.kilocalories(kcal),protein=protein?.let{Mass.grams(it)},
            sodium=sodium?.let{Mass.milligrams(it)})
    }
    @Test fun mirrorsAreMatchedOneForOneAndCanSupplyMissingNutrients() {
        val a=meal("a")
        val second=meal("b")
        val mirror=meal("mirror","other",name=" EGG ",sodium=75.0)
        val result=uniqueFood(listOf(a,a,second,mirror),owner)
        assertEquals(2,result.duplicates)
        assertEquals(2,result.entries.size)
        val summary=result.summary(day,day,zone,owner)
        assertEquals("Health Connect",summary.str("source"))
        assertEquals(220.0,summary.getValue("totals").jsonObject.num("calories")!!,0.0)
        assertEquals(75.0,summary.getValue("totals").jsonObject.num("sodium_mg")!!,0.001)
        assertEquals("1",summary.getValue("incomplete").jsonObject.str("sodium_mg"))
        assertEquals(setOf("a","b"),summary.objects("meals").map{it.str("recordId")}.toSet())
    }
    @Test fun unknownNutrientsCannotStealAMoreSpecificMatch() {
        val rows=listOf(meal("a",protein=null),meal("b",protein=8.0),
            meal("c","second",protein=8.0),meal("d","second",protein=7.0))
        for(order in listOf(rows,rows.reversed())) {
            val result=uniqueFood(order,owner)
            assertEquals(2,result.duplicates)
            assertEquals(2,result.entries.size)
            assertEquals(15.0,sums(result.entries).num("protein_g")!!,0.0)
        }
    }
    @Test fun guardOnlyLimitsAmbiguousMultiSourceGroups() {
        val many=(1..81).map{meal("entry-$it")}
        assertEquals(81,uniqueFood(many,owner).entries.size)
        val conflict=many+meal("b","second",protein=7.0)+meal("c","third",protein=9.0)
        val failure=assertThrows(BridgeFailure::class.java){uniqueFood(conflict,owner)}
        assertEquals("AMBIGUOUS_MEALS",failure.code)
    }
    @Test fun isolatedServingNeedsItsOwnSlot() {
        val a=(1..9).map{meal("a$it",protein=it.toDouble())}
        val b=(1..9).map{meal("b$it","second",protein=null,sodium=it.toDouble())}
        val isolated=meal("c","third",protein=10.0,sodium=10.0)
        val result=uniqueFood(a+b+isolated,owner)
        assertEquals(10,result.entries.size)
        assertEquals(9,result.duplicates)
        assertEquals(55.0,sums(result.entries).num("sodium_mg")!!,0.001)
    }
    @Test fun thirdSourceCanResolveAnEarlierAmbiguousServing() {
        val rows=listOf(meal("a",protein=7.0),meal("b",protein=8.0),
            meal("c","second",protein=null,sodium=75.0),
            meal("d","third",protein=7.0,sodium=50.0),meal("e","third",protein=8.0,sodium=75.0))
        for(order in listOf(rows,rows.reversed())) {
            val result=uniqueFood(order,owner)
            assertEquals(3,result.duplicates)
            assertEquals(2,result.entries.size)
            assertEquals(15.0,sums(result.entries).num("protein_g")!!,0.0)
            assertEquals(125.0,sums(result.entries).num("sodium_mg")!!,0.001)
            assertEquals(setOf("a","b"),result.entries.map{it.record.metadata.id}.toSet())
        }
    }
    @Test fun summaryCommandsKeepRequestZone() {
        val clock=ZonedDateTime.ofInstant(start,ZoneId.of("Pacific/Honolulu"))
        val daily=parseCall("get_daily_summary",buildJsonObject{},clock) as Command.Summary
        val week=parseCall("get_weekly_summary",buildJsonObject{},clock) as Command.Window
        assertEquals(clock.zone,daily.zone)
        assertEquals(clock.zone,week.zone)
        assertEquals(daily.date,week.last)
        assertEquals(dayWindow(daily.date,clock.zone).second,week.interval().second)
    }
    @Test fun reportingWindowUsesCapturedZoneOnDstChange() {
        val date=LocalDate.of(2026,3,8)
        val reportingZone=ZoneId.of("America/New_York")
        val interval=Command.Window("get_weekly_summary",date,date).interval(reportingZone)
        assertEquals(dayWindow(date,reportingZone),interval)
        assertEquals(23L,Duration.between(interval.first,interval.second).toHours())
    }
    @Test fun editsUseTheLatestVersionWithinTheirSource() {
        val old=meal("old",client="food-1",version=2)
        val fresh=meal("new",client="food-1",version=3,kcal=115.0)
        val other=meal("other","different-app",time=start.plusSeconds(1),client="food-1",version=2)
        for(rows in listOf(listOf(old,fresh,other),listOf(other,fresh,old))){
            val result=uniqueFood(rows,owner)
            assertEquals(listOf("new","other"),result.entries.map{it.record.metadata.id})
        }
    }
    @Test fun equalCaloriesDoNotIdentifyAMeal() {
        val rows=listOf(meal("a"),meal("b","other",protein=7.0),meal("c","other",name="Juice"),
            meal("d","other",time=start.plusSeconds(1)),meal("e","other",name=""))
        assertEquals(5,uniqueFood(rows,owner).entries.size)
        assertEquals(2,uniqueFood(listOf(meal(""),meal("")),owner).entries.size)
    }
    @Test fun weeklyTotalsAreFromTheSameRecordsAsDailyBreakdowns() {
        val rows=listOf(meal("1",time=start.minusMillis(1)),meal("2"),meal("2"))
        val week=uniqueFood(rows,owner).summary(day.minusDays(6),day,zone,owner)
        assertEquals(7,week.objects("rows").size)
        assertEquals(2,week.num("daysLogged")!!.toInt())
        assertEquals(2,week.objects("meals").size)
        assertNull(week.objects("rows").first().num("calories"))
        assertEquals(220.0,week.getValue("totals").jsonObject.num("calories")!!,0.0)
        assertEquals(220.0,week.objects("rows").mapNotNull{it.num("calories")}.sum(),0.0)
        assertEquals(listOf(1,1),week.objects("rows").takeLast(2).map{it.num("meals")!!.toInt()})
    }
    @Test fun noFoodMeansUnknownIntakeAndNoFallback()= runBlocking {
        for(tool in listOf("get_daily_summary","get_weekly_summary")){
            val q=Command.Window(tool,if(tool=="get_daily_summary")day else day.minusDays(6),day)
            var calls=0
            val health=suspend { buildJsonObject { put("steps",100) } }
            val denied=combinedSummary(q,zone,{calls++;throw BridgeFailure("CONNECT_PERMISSION","Denied")},health)
            assertEquals(1,calls)
            assertEquals("Health Connect",denied.getValue("nutrition").jsonObject.str("source"))
            assertTrue("error" in denied.getValue("nutrition").jsonObject)
            assertEquals("100",denied.str("steps"))
            val data=combinedSummary(q,zone,{calls++;uniqueFood(emptyList(),owner).summary(q.first,q.last,zone,owner)},health)
            assertEquals(2,calls)
            val food=data.getValue("nutrition").jsonObject
            assertEquals(0,food.objects("meals").size)
            assertNull(food.getValue("totals").jsonObject.num("calories"))
        }
    }
    @Test fun weeklySamsungReadsExcludeAllFoodAndNutrition()= runBlocking {
        val q=Command.Window("get_weekly_summary",day.minusDays(6),day)
        val names=mutableListOf<String>()
        weeklyHealth(q){names+=it;series(q,it,"",emptyMap())}
        assertEquals(listOf("steps","active_calories","active_time","distance","heart_rate","energy_scores","sleep_trends"),names)
    }
}
