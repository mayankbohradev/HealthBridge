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
private suspend fun HealthConnectNutritionManager.caffeine(q:Command.Wellness,logs:JsonObject,from:Instant,
    sources:MutableMap<String,JsonElement>):List<JsonObject> {
    val hc=section {
        val nutrition=records(from.atZone(q.zone).toLocalDate(),q.zone,q.last)
        buildJsonObject {
            putJsonArray("events") {
                nutrition.filter{it.startTime>=from && it.startTime<q.end}.forEach { r ->
                    val mg=r.caffeine?.inMilligrams
                    if(mg!=null && mg.isFinite() && mg>0)addJsonObject {
                        put("time",r.startTime.toString());put("mg",mg);put("source",r.metadata.dataOrigin.packageName)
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
private suspend fun BridgeApp.snapshot(q:Command.Wellness,logs:JsonObject):JsonObject {
    val sources=linkedMapOf<String,JsonElement>()
    val goals=samsung.goals(Command.Window("get_sleep_goals",q.last,q.last))
    fun goal(key:String):String?=(goals[key] as? JsonObject)?.str("value")
    val settings=wellnessSettings(q,goal("bedtime"),goal("wakeTime"))
    sources["bedtime"]=JsonPrimitive(if("bedtime" in q.args)"override" else if(settings.str("bedtime")!=null)"sleep goal" else "unavailable")
    sources["wakeTime"]=JsonPrimitive(if("wake_time" in q.args)"override" else if(settings.str("wakeTime")!=null)"sleep goal" else "unavailable")
    val nights=nightly(q,sources)
    val doses=connect.caffeine(q,logs,q.at.minus(Duration.ofHours(48)),sources)
    val sessions=samsung.training(q.copy(first=q.last.minusDays(6)),logs)
    val training=sessions.objects("rows")
    sources["exercise"]=JsonPrimitive(sessions.stateOf(training.size))
    val data=buildJsonObject {
        put("zone",q.zone.id);put("asOf",q.at.toString());put("settings",settings)
        put("nights",JsonArray(nights));put("training",JsonArray(training))
        put("events",JsonArray(doses));put("checkIns",JsonArray(checkIns(q,logs)))
        put("sources",JsonObject(sources))
    }
    if(data.toString().length>360000)throw BridgeFailure("SNAPSHOT_LIMIT","Too many records in this snapshot. Use individual paged tools.")
    return data
}

// Check current grants before serving a previous report derived from phone data.
private suspend fun BridgeApp.requireReportAccess(snapshot:JsonObject) {
    val sources=snapshot.getValue("sources").jsonObject
    val samsungGrants=samsung.availability()["samsung"] as? JsonObject
    val health=connect.status()
    val grants=mapOf("sleep" to "sleep","exercise" to "exercise","bpm" to "heart_rate",
        "skinC" to "skin_temperature","spo2" to "blood_oxygen","bedtime" to "sleep_goal","wakeTime" to "sleep_goal")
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
