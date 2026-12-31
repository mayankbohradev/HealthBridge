package dev.healthbridge
import java.time.*
import kotlinx.serialization.json.*
import org.junit.Test
import org.junit.Assert.*

class V3Test {
    private val now = ZonedDateTime.parse("2026-04-03T12:00:00+05:30")
    private fun call(tool:String,args:String="{}") = parseCall(tool,Json.parseToJsonElement(args).jsonObject, now)
    @Test fun allToolsAreDocumentedAndCallable() {
        val extra = setOf("get_steps",
            "get_distance",
            "get_active_time",
            "get_active_calories",
            "get_total_calories",
            "get_floors_climbed",
            "get_water_intake",
            "get_heart_rate",
            "get_blood_oxygen",
            "get_skin_temperature",
            "get_body_temperature",
            "get_blood_pressure",
            "get_blood_glucose",
            "get_energy_scores",
            "get_sleep_apnea",
            "get_irregular_rhythm_notifications",
            "get_sleep_stages",
            "get_workout_details",
            "get_workout_route",
            "get_body_history",
            "get_samsung_nutrition",
            "get_meal",
            "get_meal_diary",
            "get_macro_trends",
            "get_activity_goals",
            "get_sleep_goals",
            "get_nutrition_goals",
            "get_health_profile",
            "get_metric_availability",
            "get_period_comparison",
            "get_activity_trends",
            "get_workout_summary",
            "get_sleep_trends",
            "get_meal_preview")
        assertEquals(71, definitions.size)
        assertTrue(definitions.keys.containsAll(extra))
        for (t in extra) {
            assertTrue(t,definitions.getValue(t).description.length>=65)
            if (t !in setOf("get_meal_preview","get_workout_route","get_workout_details")) call(t)
        }
    }
    @Test fun weeklyHealthSummaryUsesOneBoundedCalendarWindow() {
        val week=call("get_weekly_summary") as Command.Window
        assertEquals(7,week.days())
        assertEquals(now.toLocalDate(),week.last)
        val partial=call("get_weekly_summary","""{"start_date":"2026-04-01","end_date":"2026-04-02"}""") as Command.Window
        assertEquals(2,partial.days())
        for(bad in listOf("""{"days":8}""","""{"source":"Samsung Health"}""","""{"end_date":"2026-04-04"}"""))
            assertThrows(IllegalArgumentException::class.java){call("get_weekly_summary",bad)}
    }
    @Test fun mealLookupsAreBoundedReads() {
        val today=call("get_meal") as Command.Window
        assertEquals(now.toLocalDate(),today.first)
        assertEquals(today.first,today.last)
        assertNull(today.mealType)
        val dinner=call("get_meal","""{"date":"2026-04-01","meal_type":"dinner"}""") as Command.Window
        assertEquals("dinner",dinner.mealType)
        assertEquals(LocalDate.parse("2026-04-01"),dinner.last)
        for (bad in listOf("""{"days":1}""","""{"date":"2026-04-05"}""","""{"meal_type":"other"}""",
            """{"source":"Samsung Health"}""","""{"calories":100}""","""{"save":true}""")) {
            assertThrows(IllegalArgumentException::class.java) { call("get_meal",bad) }
        }
    }
    @Test fun rangesAreBoundedAndInclusive() {
        call("get_steps","""{"start_date":"2026-02-01","end_date":"2026-02-28"}""")
        for (args in listOf("""{"days":0}""","""{"days":91}""","""{"start_date":"2026-01-01","days":7}""",
            """{"start_date":"2026-04-03","end_date":"2026-04-02"}""","""{"end_date":"2027-05-04"}""")) {
            assertThrows(IllegalArgumentException::class.java) { call("get_steps",args) }
        }
        assertThrows(IllegalArgumentException::class.java) { call("get_period_comparison","""{"metric":"fake"}""") }
    }
    @Test fun missingDaysAreNotZerosAndPeriodsRemainEqual() {
        val q=call("get_steps","""{"days":4}""") as Command.Window
        val rows=series(q,"steps","steps",mapOf(q.first to 0,q.last to 44))
        val result=compareSeries(rows,2)
        assertEquals(1,result.getValue("previous").jsonObject.getValue("daysObserved").jsonPrimitive.int)
        assertEquals(JsonNull,result["changePercent"])
        assertEquals(44.0,result.getValue("change").jsonPrimitive.double,0.0)
        assertEquals(JsonNull,rows.getValue("rows").jsonArray[2].jsonObject["value"])
        assertEquals(25,samsungTypes.size)
    }

    @Test fun privateDataRequiresPerAgentConsent() {
        val a=Agent("Example","example",true)
        val food=call("get_samsung_nutrition")
        assertFalse(personalAllowed(food,a))
        assertFalse(personalAllowed(food,null))
        assertFalse(personalAllowed(food,a.changePersonal(true)))
        assertTrue(personalAllowed(food,a.changeFood(true)))
        val profile=call("get_health_profile")
        val route=call("get_workout_route","""{"start":"2026-04-02T00:00:00Z"}""")
        for (q in listOf(profile,route)) {
            assertFalse(personalAllowed(q,null))
            assertFalse(personalAllowed(q,a))
            assertTrue(personalAllowed(q,a.changePersonal(true)))
            assertFalse(personalAllowed(q,a.changePersonal(true).changePersonal(false)))
        }
    }

    @Test fun glucosePagesAndRollbackDiscovery() {
        val samples=List(288){buildJsonObject{put("i",it)}}
        val a=rowsOf(samples,paged=true)
        val q=call("get_blood_glucose","""{"offset":250}""") as Command.Window
        val b=rowsOf(samples,offset=q.offset,paged=true)
        assertEquals(250,a.getValue("nextOffset").jsonPrimitive.int)
        assertEquals(samples,a.getValue("rows").jsonArray+b.getValue("rows").jsonArray)
        assertFalse("nextOffset" in b)
        assertThrows(IllegalArgumentException::class.java){call("get_blood_glucose","""{"offset":-1}""")}
        val reads=definitions.keys.filter(::isReadTool)
        assertTrue(knownReadCatalog(reads))
        assertTrue(knownReadCatalog(reads-"get_bedtime_forecast"))
        assertTrue(knownReadCatalog(reads.filterNot{it=="get_bedtime_forecast" || it in caffeineInsightNames || it=="get_beverage_profiles"}))
        assertTrue(knownReadCatalog(reads-"get_weekly_summary"))
        assertTrue(knownReadCatalog(reads-"get_bedtime_forecast"-"get_weekly_summary"))
        assertTrue(knownReadCatalog(reads.filterNot{it in wellnessNames || it=="get_weekly_summary"}))
        assertTrue(knownReadCatalog(reads.take(5)))
        assertFalse(knownReadCatalog(reads.take(4)))
        assertFalse(knownReadCatalog(reads+"log_nutrition"))
    }
    @Test fun previewIsNeverAWrite() {
        val a="""{"meal_type":"lunch","food_name":"Dal","calories":194,"protein_g":10,"carbs_g":25,"fat_g":6}"""
        val preview=call("get_meal_preview",a) as Command.Preview
        assertEquals("Dal",mealFields(preview.meal).getValue("food_name").jsonPrimitive.content)
        assertEquals(call("log_nutrition",a),preview.meal)
        assertTrue(call("log_nutrition",a) is Command.Log)
    }
}
