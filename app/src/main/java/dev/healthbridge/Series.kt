package dev.healthbridge

import java.time.*
import java.time.temporal.ChronoUnit
import com.samsung.android.sdk.health.data.request.*
import com.samsung.android.sdk.health.data.request.DataType.*
import com.samsung.android.sdk.health.data.data.AggregateOperation
import com.samsung.android.sdk.health.data.permission.*
import kotlinx.serialization.json.*

internal val clinicalAccess = setOf("blood_pressure","blood_glucose","body_temperature","irregular_rhythm","sleep_apnea")
internal val identityAccess = setOf("profile","exercise_location")
internal val optionalAccess = clinicalAccess + identityAccess
internal val samsungTypes = with(DataTypes) { linkedMapOf(
    "steps" to STEPS, "sleep" to SLEEP, "exercise" to EXERCISE, "heart_rate" to HEART_RATE,
    "blood_oxygen" to BLOOD_OXYGEN, "skin_temperature" to SKIN_TEMPERATURE, "energy" to ENERGY_SCORE,
    "activity" to ACTIVITY_SUMMARY, "body_composition" to BODY_COMPOSITION, "nutrition" to NUTRITION,
    "water" to WATER_INTAKE, "floors" to FLOORS_CLIMBED, "step_goal" to STEPS_GOAL, "sleep_goal" to SLEEP_GOAL,
    "water_goal" to WATER_INTAKE_GOAL, "time_goal" to ACTIVE_TIME_GOAL, "calorie_goal" to ACTIVE_CALORIES_BURNED_GOAL,
    "nutrition_goal" to NUTRITION_GOAL, "blood_pressure" to BLOOD_PRESSURE,"blood_glucose" to BLOOD_GLUCOSE,
    "body_temperature" to BODY_TEMPERATURE, "irregular_rhythm" to IRREGULAR_HEART_RHYTHM_NOTIFICATION,
    "sleep_apnea" to SLEEP_APNEA,"profile" to USER_PROFILE,"exercise_location" to EXERCISE_LOCATION
) }

internal fun Command.Window.days() = ChronoUnit.DAYS.between(first,last).toInt()+1
internal fun Command.Window.dates() = List(days()) { first.plusDays(it.toLong()) }
internal fun Command.Window.frame() = buildJsonObject {
    put("startDate",first.toString());put("endDate",last.toString());put("timeZone",zone.id)
}
internal fun Command.Window.interval(zone:ZoneId=this.zone): Pair<Instant,Instant> {
    return first.atStartOfDay(zone).toInstant() to last.plusDays(1).atStartOfDay(zone).toInstant()
}
internal fun rowsOf(rows:List<JsonObject>,max:Int=250,offset:Int=0,paged:Boolean=false) = buildJsonObject {
    val start=offset.coerceIn(0,rows.size)
    val end=start+minOf(max,rows.size-start)
    put("rows",JsonArray(rows.subList(start,end)));put("count",rows.size);put("truncated",end<rows.size)
    if(paged){
        put("offset",start)
        if(end<rows.size)put("nextOffset",end)
    }
}

internal fun series(q:Command.Window, metric:String, unit:String, values:Map<LocalDate,Number?>,
                    details:Map<LocalDate,JsonObject> = emptyMap()) = buildJsonObject {
    put("metric",metric);put("unit",unit)
    putJsonArray("rows") {
        for (day in q.dates()) addJsonObject {
            put("date",day.toString());put("value",values[day])
            details[day]?.forEach { (k,v) -> put(k,v) }
        }
    }
}
internal fun compareSeries(input:JsonObject, size:Int):JsonObject {
    if ("error" in input) return input
    val rows=input.getValue("rows").jsonArray
    require(rows.size==2*size)
    fun stats(part:List<JsonElement>) = buildJsonObject {
        val values=part.mapNotNull { it.jsonObject["value"]?.jsonPrimitive?.doubleOrNull }
        put("startDate",part.first().jsonObject.getValue("date"))
        put("endDate",part.last().jsonObject.getValue("date"))
        put("daysObserved",values.size)
        put("dailyMean",values.takeIf { it.isNotEmpty() }?.average())
    }
    val previous=stats(rows.take(size));val current=stats(rows.drop(size))
    val a=previous["dailyMean"]?.jsonPrimitive?.doubleOrNull
    val b=current["dailyMean"]?.jsonPrimitive?.doubleOrNull
    val delta=if(a!=null && b!=null) b-a else null
    return buildJsonObject {
        put("metric",input.getValue("metric"));put("unit",input.getValue("unit"))
        put("previous",previous);put("current",current);put("change",delta)
        put("changePercent",if(delta!=null && a!=null && a!=0.0) delta/a*100 else null)
        put("rows",rows)
    }
}

internal suspend fun SamsungHealthManager.availability() = section {
    val allowed=grants()
    buildJsonObject {
        putJsonObject("samsung") {
            samsungTypes.forEach { (name,type) -> put(name,Permission.of(type,AccessType.READ) in allowed) }
        }
        put("note","Access does not imply recorded samples. Profile and route sharing also require an agent opt-in.")
    }
}

private suspend fun <T:Any> SamsungHealthManager.grouped(q:Command.Window, metric:String, unit:String, type:DataType,
    op:AggregateOperation<T,AggregateRequest.LocalTimeBuilder<T>>, value:(T)->Number):JsonObject = read(type) {
    val days=sortedMapOf<LocalDate,Number>()
    val filter=LocalTimeFilter.of(q.first.atStartOfDay(),q.last.plusDays(1).atStartOfDay())
    var token:String?=null
    do {
        val builder=op.requestBuilder.setLocalTimeFilterWithGroup(filter, LocalTimeGroup.of(LocalTimeGroupUnit.DAILY,1))
        token?.let { builder.setPageToken(it) }
        val result=store.aggregateData(builder.build())
        result.dataList.forEach { row ->
            val day=row.getStartLocalDateTime().toLocalDate()
            val v=row.value
            if (v!=null) days[day]=value(v)
        }
        token=result.pageToken
    } while (!token.isNullOrEmpty())
    series(q,metric,unit,days)
}

internal suspend fun SamsungHealthManager.dailyMetric(q:Command.Window,metric:String,zone:ZoneId=q.zone):JsonObject {
    val (begin,end)=q.interval(zone)
    return when(metric) {
        "steps" -> grouped(q,metric,"steps",DataTypes.STEPS,StepsType.TOTAL){it}
        "floors_climbed" -> grouped(q,metric,"floors",DataTypes.FLOORS_CLIMBED,FloorsClimbedType.TOTAL){it}
        "active_time" -> grouped(q,metric,"min",DataTypes.ACTIVITY_SUMMARY,ActivitySummaryType.TOTAL_ACTIVE_TIME){it.seconds/60.0}
        "active_calories" -> grouped(q,metric,"kcal",DataTypes.ACTIVITY_SUMMARY,ActivitySummaryType.TOTAL_ACTIVE_CALORIES_BURNED){it}
        "total_calories" -> grouped(q,metric,"kcal",DataTypes.ACTIVITY_SUMMARY,ActivitySummaryType.TOTAL_CALORIES_BURNED){it}
        "distance" -> grouped(q,metric,"m",DataTypes.ACTIVITY_SUMMARY,ActivitySummaryType.TOTAL_DISTANCE){it}
        "water_intake" -> read(DataTypes.WATER_INTAKE) {
            val values=points(DataTypes.WATER_INTAKE,begin,end).filter { it.startTime>=begin && it.startTime<end }
                .groupBy { it.startTime.atZone(zone).toLocalDate() }
                .mapValues { (_,items)->items.mapNotNull{it.getValue(WaterIntakeType.AMOUNT)?.toDouble()}.takeIf{it.isNotEmpty()}?.sum() }
            series(q,metric,"mL",values)
        }
        "energy_scores" -> {
            val d=energy(q.first,q.last.plusDays(1))
            if("error" in d) d else series(q,metric,"score",d.getValue("daily").jsonArray.associate {
                LocalDate.parse(it.jsonObject.getValue("date").jsonPrimitive.content) to it.jsonObject["score"]?.jsonPrimitive?.doubleOrNull
            })
        }
        "heart_rate","blood_oxygen","skin_temperature" -> dailySamples(q,metric,zone)
        "sleep_trends" -> sleepDetail(q,false,zone)
        else -> error("Unknown series")
    }
}

private suspend fun SamsungHealthManager.dailySamples(q:Command.Window,metric:String,zone:ZoneId):JsonObject {
    val (start,end)=q.interval(zone)
    val unit=when(metric) { "heart_rate"->"bpm"; "blood_oxygen"->"%"; else->"°C" }
    val days=sortedMapOf<LocalDate,Samples>()
    fun add(t: Instant, v:Float?, lo:Float?, hi:Float?) {
        if(t>=start && t<end) days.getOrPut(t.atZone(zone).toLocalDate()){ Samples(unit) }.add(v,lo,hi,t)
    }
    return read(samsungTypes.getValue(metric)) {
        when(metric) {
            "heart_rate" -> points(DataTypes.HEART_RATE,start,end).forEach { p ->
                val s=p.getValue(HeartRateType.SERIES_DATA)
                if(s.isNullOrEmpty()) add(p.startTime,p.getValue(HeartRateType.HEART_RATE),p.getValue(HeartRateType.MIN_HEART_RATE),p.getValue(HeartRateType.MAX_HEART_RATE))
                else s.forEach { add(it.startTime,it.heartRate,it.min,it.max) }
            }
            "blood_oxygen" -> points(DataTypes.BLOOD_OXYGEN,start,end).forEach { p ->
                val s=p.getValue(BloodOxygenType.SERIES_DATA)
                if(s.isNullOrEmpty()) add(p.startTime,p.getValue(BloodOxygenType.OXYGEN_SATURATION),p.getValue(BloodOxygenType.MIN_OXYGEN_SATURATION),p.getValue(BloodOxygenType.MAX_OXYGEN_SATURATION))
                else s.forEach { add(it.startTime,it.oxygenSaturation,it.min,it.max) }
            }
            else -> points(DataTypes.SKIN_TEMPERATURE,start,end).forEach { p ->
                val s=p.getValue(SkinTemperatureType.SERIES_DATA)
                if(s.isNullOrEmpty()) add(p.startTime,p.getValue(SkinTemperatureType.SKIN_TEMPERATURE),p.getValue(SkinTemperatureType.MIN_SKIN_TEMPERATURE),p.getValue(SkinTemperatureType.MAX_SKIN_TEMPERATURE))
                else s.forEach { add(it.startTime,it.skinTemperature,it.min,it.max) }
            }
        }
        val details=days.mapValues { it.value.json() }
        series(q,metric,unit,details.mapValues {it.value["average"]?.jsonPrimitive?.doubleOrNull},details)
    }
}

internal suspend fun SamsungHealthManager.goals(q:Command.Window):JsonObject {
    // Samsung LAST carries forward the most recent setting even if no change occurred that day.
    // https://developer.samsung.com/health/data/api-reference/-shd/com.samsung.android.sdk.health.data.request/-data-type/-steps-goal-type/-companion/-l-a-s-t.html
    val filter=LocalDateFilter.of(q.last,q.last.plusDays(1),true,false)
    suspend fun <T:Any> goal(type:DataType,op:AggregateOperation<T,AggregateRequest.AllSourceLocalDateBuilder<T>>) = read(type) {
        val value=store.aggregateData(op.requestBuilder.setLocalDateFilter(filter).build()).dataList.firstOrNull()?.value
        buildJsonObject { when(value) {
            is Number -> put("value",value)
            is Duration -> put("value",value.seconds/60.0)
            else -> put("value",value?.toString())
        } }
    }
    val result=linkedMapOf<String,JsonElement>()
    when(q.tool) {
        "get_activity_goals" -> {
            result["steps"]=goal(DataTypes.STEPS_GOAL,StepsGoalType.LAST)
            result["activeMinutes"]=goal(DataTypes.ACTIVE_TIME_GOAL,ActiveTimeGoalType.LAST)
            result["activeKcal"]=goal(DataTypes.ACTIVE_CALORIES_BURNED_GOAL,ActiveCaloriesBurnedGoalType.LAST)
        }
        "get_sleep_goals" -> {
            result["bedtime"]=goal(DataTypes.SLEEP_GOAL,SleepGoalType.LAST_BED_TIME)
            result["wakeTime"]=goal(DataTypes.SLEEP_GOAL,SleepGoalType.LAST_WAKE_UP_TIME)
        }
        else -> {
            result["caloriesKcal"]=goal(DataTypes.NUTRITION_GOAL,NutritionGoalType.LAST_CALORIES)
            result["waterMl"]=goal(DataTypes.WATER_INTAKE_GOAL,WaterIntakeGoalType.LAST)
        }
    }
    return JsonObject(result)
}
