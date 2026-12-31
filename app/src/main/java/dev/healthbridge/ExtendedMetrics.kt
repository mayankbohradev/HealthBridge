package dev.healthbridge

import com.samsung.android.sdk.health.data.data.HealthDataPoint
import com.samsung.android.sdk.health.data.request.*
import com.samsung.android.sdk.health.data.request.DataType.*
import java.time.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal suspend fun SamsungHealthManager.sleepDetail(q:Command.Window,stages:Boolean,zone:ZoneId=ZoneId.systemDefault()) = read(DataTypes.SLEEP) {
    val rows=points(DataTypes.SLEEP,q.first.minusDays(1).atStartOfDay(zone).toInstant(),q.interval(zone).second)
        .filter { it.endTime?.atZone(zone)?.toLocalDate()?.let { d->d>=q.first && d<=q.last }==true }
    if(stages) {
        val list=rows.flatMap { r ->
            val date=r.endTime?.atZone(zone)?.toLocalDate()
            r.getValue(SleepType.SESSIONS).orEmpty().flatMap { it.stages.orEmpty() }.map {
                buildJsonObject {
                    put("date",date.toString());put("stage",it.stage.name)
                    put("start",it.startTime.atZone(zone).toOffsetDateTime().toString())
                    put("end",it.endTime.atZone(zone).toOffsetDateTime().toString())
                    put("minutes",Duration.between(it.startTime,it.endTime).seconds/60.0)
                }
            }
        }
        rowsOf(list,1200)
    } else {
        val days=rows.groupBy { requireNotNull(it.endTime).atZone(zone).toLocalDate() }.mapValues { sleepJson(it.value,zone) }
        series(q,"sleep_trends","min",days.mapValues { it.value["totalMinutes"]?.jsonPrimitive?.longOrNull },days)
    }
}

private suspend fun SamsungHealthManager.exercise(q:Command.Window):JsonObject = read(DataTypes.EXERCISE) {
    val (begin,end)=q.interval()
    val sessions=points(DataTypes.EXERCISE,begin,end).flatMap { it.getValue(ExerciseType.SESSIONS).orEmpty() }
        .filter { it.startTime>=begin && it.startTime<end }
    if(q.tool=="get_workout_summary") {
        rowsOf(sessions.groupBy { it.exerciseType.name }.map { (sport,group) ->
            buildJsonObject {
                put("sport",sport);put("sessions",group.size);put("minutes",group.sumOf{it.duration.seconds}/60.0)
                put("calories",group.sumOf { it.calories.toDouble() })
                put("distanceMeters",group.mapNotNull{it.distance?.toDouble()}.takeIf{it.isNotEmpty()}?.sum())
            }
        })
    } else {
        val s=sessions.firstOrNull { it.startTime==q.session } ?: throw BridgeFailure("WORKOUT_MISSING","Use the start timestamp from get_workouts.")
        if(q.tool=="get_workout_route") {
            val route=s.route.orEmpty()
            val count=minOf(400,route.size)
            buildJsonObject {
                put("start",s.startTime.toString());put("sourcePoints",route.size);put("sampled",count<route.size)
                putJsonArray("rows") {
                    repeat(count) { i ->
                        val p=route[(i.toLong()*(route.size-1)/maxOf(1,count-1)).toInt()]
                        addJsonObject {
                            put("time",p.timestamp.toString());put("latitude",p.latitude)
                            put("longitude",p.longitude);put("altitudeMeters",p.altitude)
                        }
                    }
                }
            }
        } else buildJsonObject {
            put("type",s.customTitle ?: s.exerciseType.name);put("start",s.startTime.toString());put("end",s.endTime.toString())
            put("durationSeconds",s.duration.seconds);put("distanceMeters",s.distance);put("calories",s.calories)
            put("averageBpm",s.meanHeartRate);put("minBpm",s.minHeartRate);put("maxBpm",s.maxHeartRate)
            put("meanSpeedMps",s.meanSpeed);put("maxSpeedMps",s.maxSpeed);put("meanCadence",s.meanCadence)
            put("maxCadence",s.maxCadence);put("ascentMeters",s.altitudeGain);put("descentMeters",s.altitudeLoss)
            put("meanPowerW",s.meanPower);put("maxPowerW",s.maxPower);put("vo2Max",s.vo2Max);put("autoDetected",s.autoDetected)
            put("count",s.count);put("countType",s.countType.name)
        }
    }
}

private fun food(row:HealthDataPoint) = buildJsonObject {
    put("time",row.startTime.toString());put("food_name",row.getValue(NutritionType.TITLE))
    put("meal_type",row.getValue(NutritionType.MEAL_TYPE)?.name)
    put("calories",row.getValue(NutritionType.CALORIES));put("protein_g",row.getValue(NutritionType.PROTEIN))
    put("carbs_g",row.getValue(NutritionType.CARBOHYDRATE));put("fat_g",row.getValue(NutritionType.TOTAL_FAT))
    put("saturated_g",row.getValue(NutritionType.SATURATED_FAT));put("trans_g",row.getValue(NutritionType.TRANS_FAT))
    put("polyunsaturated_g",row.getValue(NutritionType.POLYSATURATED_FAT));put("monounsaturated_g",row.getValue(NutritionType.MONOSATURATED_FAT))
    put("sugar_g",row.getValue(NutritionType.SUGAR));put("fiber_g",row.getValue(NutritionType.DIETARY_FIBER))
    put("sodium_mg",row.getValue(NutritionType.SODIUM));put("potassium_mg",row.getValue(NutritionType.POTASSIUM))
    put("cholesterol_mg",row.getValue(NutritionType.CHOLESTEROL));put("calcium_mg",row.getValue(NutritionType.CALCIUM))
    put("iron_mg",row.getValue(NutritionType.IRON));put("vitaminA_mcg",row.getValue(NutritionType.VITAMIN_A))
    put("vitaminC_mg",row.getValue(NutritionType.VITAMIN_C))
}

private suspend fun SamsungHealthManager.recordSeries(q:Command.Window,type:TimedType,
    convert:(HealthDataPoint)->JsonObject) = read(type as DataType) {
    val (start,end)=q.interval()
    rowsOf(points(type,start,end).filter {it.startTime>=start && it.startTime<end}.map {
        JsonObject(convert(it)+("time" to JsonPrimitive(it.startTime.toString())))
    })
}

internal suspend fun SamsungHealthManager.extended(q:Command.Window):JsonObject = withContext(Dispatchers.IO) {
    val (start,end)=q.interval()
    when(q.tool) {
        "get_period_comparison" -> {
            val full=q.copy(first=q.first.minusDays(q.days().toLong()))
            compareSeries(dailyMetric(full,q.metric),q.days())
        }
        "get_activity_trends" -> {
            val names=listOf("steps","active_time","active_calories","total_calories","distance")
            val parts=names.associateWith { dailyMetric(q,it) }
            val good=parts.filterValues { "rows" in it }
            if(good.isEmpty()) JsonObject(parts) else buildJsonObject {
                putJsonObject("units") { good.forEach { (k,v)-> put(k,v.getValue("unit")) } }
                putJsonArray("rows") {
                    q.dates().forEachIndexed { i,d -> addJsonObject {
                        put("date",d.toString());good.forEach { (k,v)->put(k,v.getValue("rows").jsonArray[i].jsonObject.getValue("value")) }
                    } }
                }
                parts.filterValues { "error" in it }.forEach { (k,v)->put(k,v) }
            }
        }
        "get_health_profile" -> read(DataTypes.USER_PROFILE) {
            val user=store.readData(DataTypes.USER_PROFILE.readDataRequestBuilder.build()).dataList.firstOrNull()
            buildJsonObject {
                put("nickname",user?.getValue(UserProfileDataType.NICKNAME))
                put("birthDate",user?.getValue(UserProfileDataType.DATE_OF_BIRTH))
                put("heightCm",user?.getValue(UserProfileDataType.HEIGHT));put("weightKg",user?.getValue(UserProfileDataType.WEIGHT))
                put("gender",user?.getValue(UserProfileDataType.GENDER)?.name)
            }
        }
        "get_sleep_stages" -> sleepDetail(q,true)
        "get_workout_route" -> read(DataTypes.EXERCISE_LOCATION) { exercise(q) }
        "get_workout_details","get_workout_summary" -> exercise(q)
        "get_activity_goals","get_sleep_goals","get_nutrition_goals" -> goals(q)
        "get_body_history" -> read(DataTypes.BODY_COMPOSITION) {
            compositionJson(points(DataTypes.BODY_COMPOSITION,start,end))
        }
        "get_samsung_nutrition" -> recordSeries(q, DataTypes.NUTRITION,::food)
        "get_body_temperature" -> recordSeries(q,DataTypes.BODY_TEMPERATURE) { r ->
            buildJsonObject { put("celsius",r.getValue(BodyTemperatureType.BODY_TEMPERATURE)) }
        }
        "get_blood_pressure" -> recordSeries(q,DataTypes.BLOOD_PRESSURE) { r ->
            buildJsonObject {
                put("systolicMmHg",r.getValue(BloodPressureType.SYSTOLIC))
                put("diastolicMmHg",r.getValue(BloodPressureType.DIASTOLIC))
                put("pulseBpm",r.getValue(BloodPressureType.PULSE_RATE));put("meanMmHg",r.getValue(BloodPressureType.MEAN))
            }
        }
        "get_blood_glucose" -> read(DataTypes.BLOOD_GLUCOSE) {
            val records=points(DataTypes.BLOOD_GLUCOSE,start,end).flatMap { r ->
                fun sample(at:Instant,level:Float?) = buildJsonObject {
                    put("time",at.toString());put("mmolPerLiter",level);put("mealStatus",r.getValue(BloodGlucoseType.MEAL_STATUS)?.name)
                    put("measurement",r.getValue(BloodGlucoseType.MEASUREMENT_TYPE)?.name)
                }
                val seq=r.getValue(BloodGlucoseType.SERIES_DATA)
                if(seq.isNullOrEmpty()) listOfNotNull(if(r.startTime>=start && r.startTime<end) sample(r.startTime,r.getValue(BloodGlucoseType.GLUCOSE_LEVEL)) else null)
                else seq.filter {it.timestamp>=start && it.timestamp<end}.map { sample(it.timestamp,it.glucose) }
            }
            rowsOf(records.sortedByDescending{ Instant.parse(it.getValue("time").jsonPrimitive.content) },offset=q.offset,paged=true)
        }
        "get_sleep_apnea" -> recordSeries(q,DataTypes.SLEEP_APNEA) { r ->
            buildJsonObject { put("detectedSign",r.getValue(SleepApneaType.DETECTED_SIGN)?.name) }
        }
        "get_irregular_rhythm_notifications" -> recordSeries(q,DataTypes.IRREGULAR_HEART_RHYTHM_NOTIFICATION) { r ->
            buildJsonObject { put("status",r.getValue(IrregularHeartRhythmNotificationType.STATUS)?.name) }
        }
        else -> dailyMetric(q,q.tool.removePrefix("get_"))
    }
}
