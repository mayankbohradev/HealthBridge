package dev.healthbridge

import java.time.ZoneId
import kotlinx.serialization.json.*

// Only this allowlist is used for the Samsung side of a weekly summary.
internal val weeklyMetrics=listOf("steps","active_calories","active_time","distance","heart_rate","energy_scores","sleep_trends")

internal suspend fun weeklyHealth(q:Command.Window,read:suspend (String)->JsonObject):JsonObject {
    val metrics=weeklyMetrics.associateWith{key->section {read(key)}}
    val values=metrics.mapValues{(_,series)->series.objects("rows").associateBy{it.str("date")}}
    if(metrics.values.all{"error" in it})return failure("SAMSUNG_UNAVAILABLE","Samsung activity and sleep are unavailable.")
    return buildJsonObject {
        putJsonArray("rows"){
            for(day in q.dates())addJsonObject {
                val date=day.toString()
                put("date",date)
                for((key,rows) in values)put(key,rows[date]?.get("value")?:JsonNull)
            }
        }
        putJsonObject("units") { metrics.forEach{(k,v)->v["unit"]?.let{put(k,it)}} }
        metrics.filterValues{"error" in it}.forEach{(k,v)->put(k,v)}
    }
}

internal suspend fun combinedSummary(q:Command.Window,zone:ZoneId,
    intake:suspend ()->JsonObject,metrics:suspend ()->JsonObject):JsonObject {
    // Read the whole intake window once. Never use Samsung as a fallback for a failed or empty diary.
    val food=section(intake)
    val health=section(metrics)
    return buildJsonObject {
        put("timeZone",zone.id);put("source","HealthBridge")
        if(q.tool=="get_daily_summary")put("date",q.last.toString())
        else {put("startDate",q.first.toString());put("endDate",q.last.toString())}
        if("error" in health)put("samsung",health) else health.forEach{(k,v)->put(k,v)}
        put("nutrition",JsonObject(food+("source" to JsonPrimitive("Health Connect"))))
        put("intakeRule",intakeRule)
        put("energyScoreDateBasis","Samsung Health recorded date")
    }
}

internal suspend fun BridgeApp.healthSummary(q:Command.Window):JsonObject {
    val zone=q.zone
    return combinedSummary(q,zone,{connect.intake(q,zone)}) {
        if(q.tool=="get_daily_summary")samsung.daily(q.last,zone)
        else weeklyHealth(q){samsung.dailyMetric(q,it,zone)}
    }
}
