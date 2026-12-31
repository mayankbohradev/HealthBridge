package dev.healthbridge

import java.time.*
import kotlinx.serialization.json.*

private fun checkIns(q:Command.Wellness,logs:JsonObject)=logs.keys.filter{it.startsWith("day/")}
    .mapNotNull{observation(logs,it,q.at)}.filter{LocalDate.parse(it.str("date")) in q.first..q.last}.sortedBy{it.str("date")}

internal fun mergeDoses(nutrition:List<JsonObject>,manual:List<JsonObject>):List<JsonObject> {
    fun key(r:JsonObject)=r.str("time") to r.num("mg")
    val existing=nutrition.map(::key).toSet()
    return (nutrition+manual.filter{key(it) !in existing})
        .sortedWith(compareBy({Instant.parse(it.str("time"))},{it.num("mg")},{it.str("source")}))
}
internal suspend fun HealthConnectNutritionManager.caffeine(q:Command.Wellness,logs:JsonObject,from:Instant,
    sources:MutableMap<String,JsonElement>, onLateMeal:(()->Unit)?=null):List<JsonObject> {
    val hc=section {
        val nutrition=records(from.atZone(q.zone).toLocalDate(),q.zone,q.last)
        buildJsonObject {
            putJsonArray("events") {
                uniqueFood(nutrition,BuildConfig.APPLICATION_ID).entries.forEach { item ->
                    val r=item.record
                    if(r.startTime<from || r.startTime>=q.end)return@forEach
                    if(onLateMeal!=null && r.startTime>=q.last.atTime(20,0).atZone(q.zone).toInstant() &&
                        r.mealFlag()?.endsWith("a")!=true && (r.energy?.inKilocalories?:0.0)>=100)onLateMeal()
                    val dose=item.caffeineInfo() ?: return@forEach
                    if(dose.mg.isFinite() && dose.mg>0)addJsonObject {
                        put("time",r.startTime.toString());put("mg",dose.mg);put("source",r.metadata.dataOrigin.packageName)
                        put("doseSource",dose.source);put("estimated",dose.estimated);put("timeEstimated",dose.timeEstimated)
                        dose.lowMg?.let{put("lowMg",it)};dose.highMg?.let{put("highMg",it)}
                    }
                }
            }
        }
    }
    val doses=hc.objects("events")
    val local=logs.filterKeys{it.startsWith("dose/")}.values.map{it.jsonObject}
        .filter{Instant.parse(it.str("time")).let{t->t>=from && t<q.end}}
    sources["nutrition"]=JsonPrimitive(hc.stateOf(doses.size))
    sources["manualDoses"]=JsonPrimitive(local.size)
    // A manually confirmed entry for exactly the same time and dose must not double a Nutrition record.
    return mergeDoses(doses,local)
}
internal suspend fun BridgeApp.snapshot(q:Command.Wellness,logs:JsonObject):JsonObject {
    val sources=linkedMapOf<String,JsonElement>()
    val goals=samsung.goals(Command.Window("get_sleep_goals",q.last,q.last))
    fun goal(key:String):String?=(goals[key] as? JsonObject)?.str("value")
    val settings=wellnessSettings(q,goal("bedtime"),goal("wakeTime"))
    sources["bedtime"]=JsonPrimitive(if("bedtime" in q.args)"override" else if(settings.str("bedtime")!=null)"sleep goal" else "unavailable")
    sources["wakeTime"]=JsonPrimitive(if("wake_time" in q.args)"override" else if(settings.str("wakeTime")!=null)"sleep goal" else "unavailable")
    val insight=q.tool in caffeineInsightNames
    val timingOnly=q.tool=="get_prediction_accuracy" || q.tool=="get_circadian_schedule"
    // The schedule needs sleep times only. Avoid 90 days of raw pulse and temperature data.
    var classified:List<JsonObject>?=null
    val nights=if(insight) {
        val sleep=samsung.sleep(q.first,q.last.plusDays(1),q.zone)
        // Preserve the original caffeine cutoff and historical comparator.
        if(timingOnly)classified=classifiedSleeps(sleep.objects("records"),q.zone,q.at)
        val selected=if(q.tool=="get_circadian_schedule")requireNotNull(classified)
            else mainSleeps(sleep,q).map { nightRow(it,emptyMap(),false) }
        sources["sleep"]=JsonPrimitive(sleep.stateOf(selected.size))
        selected
    } else nightly(q,sources)
    val since=if(insight)q.first.minusDays(1).atStartOfDay(q.zone).toInstant() else q.at.minus(Duration.ofHours(48))
    val doses=if(timingOnly)emptyList() else connect.caffeine(q,logs,since,sources)
    val sessions=if(insight)JsonObject(emptyMap()) else samsung.training(q.copy(first=q.last.minusDays(6)),logs)
    val training=sessions.objects("rows")
    if(!insight)sources["exercise"]=JsonPrimitive(sessions.stateOf(training.size))
    val data=buildJsonObject {
        put("zone",q.zone.id);put("asOf",q.at.toString());put("settings",settings)
        classified?.let{put("classifiedNights",JsonArray(it))}
        put("nights",JsonArray(nights));put("training",JsonArray(training))
        put("events",JsonArray(doses));put("checkIns",JsonArray(checkIns(q,logs)))
        if(!timingOnly)put("caffeineFreeDates",JsonArray(caffeineFreeDates(logs,q).map(::JsonPrimitive)))
        put("sources",JsonObject(sources))
    }
    val result = if (q.tool in setOf("get_caffeine_window","compute_wellness_report","get_wellness_snapshot","get_caffeine_data_quality")) {
        val context = wellnessStore.cutoffContext(q.at.atZone(q.zone), CaffeineContext(data,q.args).wake,
            bedtimeEnabled(this), data.getValue("sources").jsonObject.str("sleep") == "available",
            data.getValue("sources").jsonObject.str("nutrition") in setOf("available","no records"))
        JsonObject(data + ("cutoffContext" to context))
    } else data
    if(result.toString().length>360000)throw BridgeFailure("SNAPSHOT_LIMIT","Too many records in this snapshot. Use individual paged tools.")
    return result
}

// Check current grants before serving a previous report derived from phone data.
private suspend fun BridgeApp.requireReportAccess(snapshot:JsonObject) {
    val sources=snapshot.getValue("sources").jsonObject
    val samsungGrants=samsung.availability()["samsung"] as? JsonObject
    val health=connect.status()
    val grants=mapOf("sleep" to "sleep","exercise" to "exercise","bpm" to "heart_rate",
        "skinC" to "skin_temperature","spo2" to "blood_oxygen","bedtime" to "sleep_goal","wakeTime" to "sleep_goal")
    val learning=snapshot["cutoffContext"]?.jsonObject?.get("learning")?.jsonObject
    if ((learning?.num("pairedNights") ?: 0.0) > 0 && health.str("readNutrition") != "true")
        throw BridgeFailure("REPORT_PERMISSION","Review nutrition access before opening this report.")
    for ((source,state) in sources) {
        if(state.jsonPrimitive.content !in setOf("available","outside sleep","sleep goal"))continue
        val flag=grants[source]?.let{samsungGrants?.str(it)} ?: health.str(if(source=="nutrition")"readNutrition" else source)
        if(flag!="true") throw BridgeFailure("REPORT_PERMISSION","Review phone permissions for $source before opening this report.")
    }
}

internal suspend fun BridgeApp.wellness(q:Command.Wellness,authorize:()->Unit):JsonObject {
    val sources=linkedMapOf<String,JsonElement>()
    val logs by lazy { wellnessStore.get("logs") ?: JsonObject(emptyMap()) }
    fun result(source:String,body:JsonObject)=JsonObject(q.frame(source)+body+("sources" to JsonObject(sources)))
    return when(q.tool) {
        "get_hrv","get_resting_heart_rate","get_respiratory_rate","get_heart_rate_series" -> {
            val key=vitalKeys[q.tool] ?: "bpm"
            val set=if(key=="bpm")samsung.sensors(key,q.begin,q.end) else connect.vitals(key,q.begin,q.end)
            sources[key]=JsonPrimitive(set.state)
            val unit=when(key){"hrv"->"ms";"respiratoryRate"->"breaths/min";else->"bpm"}
            val rows=q.samplePage(set.samples)
            result(if(key=="bpm")"Samsung Health" else "Health Connect",JsonObject(rows+buildJsonObject{
                put("metric",key);put("unit",unit);put("status",set.state)
                if(key!="bpm")put("samsungCount",set.samples.count{it.source==samsungOrigin})
            }))
        }
        "get_nightly_vitals","get_nightly_heart_rate" -> {
            val nights=nightly(q,sources)
            result(if(q.tool=="get_nightly_heart_rate")"Samsung Health" else "Samsung Health and Health Connect",
                JsonObject(rowsOf(nights)+("note" to JsonPrimitive("Longest completed sleep per wake date. Pulse is the sample mean. Other values are within-sleep medians. Missing values are unknown."))))
        }
        "get_bedtime_forecast" -> bedtime.read().also { authorize() }
        in caffeineInsightNames -> {
            val input=snapshot(q,logs)
            sources.putAll(input.getValue("sources").jsonObject)
            val base=caffeineInsights(q.tool,input,q.args)
            val body=if(q.tool!="get_prediction_accuracy")base else JsonObject(base+buildJsonObject {
                val clean=JsonObject(input+("nights" to input.getValue("classifiedNights")))
                put("classifiedBacktest",bedtimeBacktest(clean))
                if("as_of" !in q.args && sources["sleep"]?.jsonPrimitive?.content=="available")
                    bedtime.scores(q.at.atZone(q.zone),clean.objects("nights"))?.let{put("prospective",it)}
            })
            authorize()
            result(if(q.tool=="get_prediction_accuracy" || q.tool=="get_circadian_schedule")"Samsung Health" else "HealthBridge and Health Connect",body)
        }
        "get_beverage_profiles" -> result("HealthBridge",buildJsonObject{put("profiles",JsonArray(beverageProfiles(logs)))})
        "save_beverage_profile" -> wellnessStore.log(q,authorize)
        "log_caffeine_free_day" -> {
            if(q.args.str("clear")!="true"){
                val events=connect.caffeine(q,logs,q.begin,sources)
                validateFreeDay(events,sources["nutrition"]?.jsonPrimitive?.content)
            }
            wellnessStore.log(q,authorize)
        }
        "get_caffeine_events" -> result("Health Connect and HealthBridge",q.page(connect.caffeine(q,logs,q.begin,sources)))
        "get_light_exposure" -> result("HealthBridge check-ins",rowsOf(checkIns(q,logs).filter{"daylight_minutes" in it}.map{
            buildJsonObject{put("date",it.str("date"));put("minutes",it.num("daylight_minutes"))}
        }))
        "get_training_sessions","get_workout_time_series","log_workout_rpe" -> {
            val data=samsung.training(q,logs)
            when {
                "error" in data -> data
                q.tool=="log_workout_rpe" -> wellnessStore.log(q,authorize)
                q.tool=="get_training_sessions" -> result("Samsung Health and HealthBridge",JsonObject(data+q.page(data.objects("rows"))))
                else -> result("Samsung Health",data)
            }
        }
        "log_daily_check_in","log_caffeine_event" -> wellnessStore.log(q,authorize)
        "compute_wellness_report","get_wellness_snapshot" -> {
            val snapshot=snapshot(q,logs)
            authorize()
            if(q.tool=="get_wellness_snapshot") JsonObject(snapshot+mapOf("snapshotHash" to JsonPrimitive(inputHash(snapshot)),
                "algorithmVersion" to JsonPrimitive(algorithm),"settingsRevision" to JsonPrimitive(inputHash(snapshot.getValue("settings")))))
            else wellnessReport(snapshot).also { wellnessStore.cache(snapshot,it,authorize) }
        }
        "get_wellness_report" -> {
            val id=q.args.str("report_id")!!
            val saved=wellnessStore.get(id) ?: throw BridgeFailure("REPORT_MISSING","No matching report on this phone.")
            val input=saved.getValue("snapshot").jsonObject
            val report=saved.getValue("report").jsonObject
            requireReportAccess(input)
            check(id==report.str("reportId") && inputHash(input)==report.str("snapshotHash"))
            if(report.str("algorithmVersion")==algorithm)check(report==wellnessReport(input))
            report
        }
        else -> error("Unknown request")
    }
}

internal fun validateFreeDay(events:List<JsonObject>,nutrition:String?) {
    if(events.isNotEmpty())throw BridgeFailure("DOSE_CONFLICT","A caffeine dose already exists for this date. Review the entries first.")
    if(nutrition !in setOf("available","no records"))throw BridgeFailure("NUTRITION_UNAVAILABLE","Check Health Connect nutrition access before confirming a caffeine-free day.")
}
