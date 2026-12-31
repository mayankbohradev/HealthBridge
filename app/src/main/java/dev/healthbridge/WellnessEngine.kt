package dev.healthbridge

import java.time.*
import kotlinx.serialization.json.*
import kotlin.math.*

internal const val algorithm="healthbridge-1.1.0"
internal fun canonicalJson(v:JsonElement):JsonElement=when(v){
    is JsonObject -> JsonObject(v.toSortedMap().mapValues{ canonicalJson(it.value) })
    is JsonArray -> JsonArray(v.map(::canonicalJson))
    else -> v
}
internal fun inputHash(v:JsonElement)=fingerprint(canonicalJson(v).toString())
internal fun round2(n:Double)=round(n*100.0)/100
internal fun median(data:List<Double>):Double? {
    if(data.isEmpty())return null
    val a=data.sorted()
    return (a[(a.size-1)/2]+a[a.size/2])/2
}
internal fun wellnessSettings(q:Command.Wellness,bed:String?,wake:String?)=buildJsonObject {
    fun clock(t:String?)=t?.let{ runCatching{ LocalTime.parse(it).toString().take(5) }.getOrNull() }
    put("bedtime",q.args.str("bedtime")?:clock(bed));put("wakeTime",q.args.str("wake_time")?:clock(wake))
    put("sleepTarget",q.args.num("target_minutes")?.toInt()?:450)
    put("opportunity",q.args.num("opportunity_minutes")?.toInt()?:450)
    put("cutoffHours",q.args.num("cutoff_hours")?.toInt()?:9)
    put("halfLifeHours",q.args.num("half_life_hours")?:5.0)
    put("zones",JsonArray(q.args.zones().map(::JsonPrimitive)))
    put("maxGapSeconds",60);put("baselineDays",28);put("minBaselineNights",7)
}

// Count only adjacent measured samples at most 60 seconds apart, weighted by the left zone.
// A missing log or one isolated sample cannot be assigned a zero load.
internal fun zoneLoad(log:List<Pair<Instant,Double>>,limits:List<Int>):JsonObject {
    val seconds=DoubleArray(5)
    log.filter{it.second.isFinite() && it.second>0}.sortedWith(compareBy({it.first},{it.second}))
        .distinctBy{it.first}.zipWithNext { a,b ->
            val delta=Duration.between(a.first,b.first).toMillis()
            if(delta in 1..60000)seconds[limits.count{a.second>=it}]+=delta/1000.0
        }
    return buildJsonObject {
        if(seconds.sum()>0) {
            put("coveredMinutes",round2(seconds.sum()/60))
            put("zoneMinutes",JsonArray(seconds.map{JsonPrimitive(round2(it/60))}))
            put("zoneLoad",round2(seconds.indices.sumOf{seconds[it]*(it+1)}/60))
        }
    }
}
private fun baseline(metric:String,source:String,today:JsonObject?,history:List<JsonObject>)=buildJsonObject {
    val current=today?.num(metric)
    val origin=today?.str(source)
    val prior=if(origin==null) emptyList() else history.filter{it.str(source)==origin}.mapNotNull{it.num(metric)}
    put("source",origin);put("current",current);put("count",prior.size)
    if(prior.size>=7 && current!=null) {
        val middle=median(prior)!!
        put("median",round2(middle));put("delta",round2(current-middle))
    }
}
private fun minuteGap(a:LocalTime,b:LocalTime):Double {
    val gap=abs(a.toSecondOfDay()-b.toSecondOfDay())
    return min(gap,86400-gap)/60.0
}

// Pure function of a bounded snapshot. No wall clock, device timezone, network or random input.
internal fun wellnessReport(snapshot:JsonObject):JsonObject {
    val settings=snapshot.getValue("settings").jsonObject
    val at=Instant.parse(snapshot.str("asOf"))
    val zone=ZoneId.of(snapshot.str("zone"))
    val day=at.atZone(zone).toLocalDate()
    val nights=snapshot.objects("nights")
    fun period(rows:List<JsonObject>,days:Int)=rows.filter {
        val d=LocalDate.parse(it.str("date"))
        d<=day && d>day.minusDays(days.toLong())
    }
    val weekly=period(nights,7).mapNotNull{it.num("minutes")}
    val recent=period(nights,14)
    val today=nights.firstOrNull{it.str("date")==day.toString()}
    val history=period(nights,29).filter{it.str("date")!=day.toString()}
    val hrv=baseline("hrvMs","hrvSource",today,history)
    val resting=baseline("restingBpm","restingSource",today,history)
    val temp=baseline("skinC","skinSource",today,history)
    val bed=settings.str("bedtime")?.let(LocalTime::parse)
    val wake=settings.str("wakeTime")?.let(LocalTime::parse)
    val proposed=wake?.minusMinutes(settings.num("opportunity")!!.toLong())
    val target=settings.num("sleepTarget")!!
    val cutoff=settings.num("cutoffHours")!!.toLong()
    fun deviation(k:String,goal:LocalTime?)=goal?.let{
        median(recent.mapNotNull{r->r.str(k)?.let{v->minuteGap(OffsetDateTime.parse(v).atZoneSameInstant(zone).toLocalTime(),goal)}})?.let(::round2)
    }
    val window=caffeineInsights("get_caffeine_window",snapshot,JsonObject(emptyMap()))
    val exposure=caffeineInsights("get_caffeine_remaining",snapshot,JsonObject(emptyMap()))
    val training=period(snapshot.objects("training"),7)
    val hash=inputHash(snapshot)
    return buildJsonObject {
        put("algorithmVersion",algorithm);put("snapshotHash",hash);put("settingsRevision",inputHash(settings))
        put("reportId",fingerprint("$algorithm/$hash"))
        put("asOf",at.toString());put("zone",zone.id);put("date",day.toString());put("settings",settings)
        put("source","HealthBridge");put("sources",snapshot["sources"]?:JsonObject(emptyMap()))
        put("todayMinutes",today?.num("minutes"));put("observedNights",weekly.size)
        if(weekly.isNotEmpty()) {
            put("averageMinutes",round2(weekly.average()))
            put("shortfallMinutes",round2(weekly.sumOf{ max(0.0,target-it) }))
        }
        put("bedtimeDeviationMinutes",deviation("bedtime",bed));put("wakeDeviationMinutes",deviation("wakeTime",wake))
        put("timingNights",recent.size)
        if(bed!=null && wake!=null)put("goalWindowMinutes",Math.floorMod(wake.toSecondOfDay()-bed.toSecondOfDay(),86400)/60)
        put("cutoff",window.str("cutoff"));put("caffeineWindow",window)
        put("opportunityBedtime",proposed?.toString())
        put("opportunityCutoff",proposed?.minusHours(cutoff)?.toString())
        put("events48h",exposure.num("events48h")?.toInt()?:0)
        for(key in listOf("remainingMg","lowMg","highMg","bedtimeMg","bedtimeLowMg","bedtimeHighMg","estimatedEvents"))
            exposure[key]?.takeUnless{it==JsonNull}?.let{put(key,it)}
        put("hrvBaseline",hrv);put("restingBaseline",resting);put("skinBaseline",temp)
        put("recovery",when {
            hrv.num("delta")==null || resting.num("delta")==null -> "insufficient"
            min(hrv.num("count")!!,resting.num("count")!!)<28 -> "provisional"
            else -> "baseline comparison"
        })
        put("priority",when {
            today?.num("minutes")==null -> "No sleep duration for this wake date"
            today.num("minutes")!!<target -> "Review sleep opportunity"
            else -> "Review recorded trends"
        })
        val exercise=(snapshot["sources"] as? JsonObject)?.str("exercise")
        if(exercise in setOf("available","no records") || training.isNotEmpty()) {
            put("sessions",training.size)
            for(metric in listOf("zoneLoad","rpeLoad","coveredMinutes")){
                val values=training.mapNotNull{it.num(metric)}
                if(values.isNotEmpty())put(metric,round2(values.sum()))
                put(metric+"Count",values.size)
            }
        }
        snapshot.objects("checkIns").firstOrNull{it.str("date")==day.toString()}?.let{put("checkIn",it)}
        put("nights",JsonArray(period(nights,7).map{n->JsonObject(n.filterKeys{it in setOf("date","minutes","sleepScore")})}))
        put("note","Seven-day totals use observed records only. Timing uses up to 14 wake dates. Baselines use the preceding 28 nights per source. Caffeine models known doses over 48 h only. Estimates are neither clinical assessments nor dosing advice.")
    }
}
