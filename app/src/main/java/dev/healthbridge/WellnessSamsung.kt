package dev.healthbridge

import com.samsung.android.sdk.health.data.request.*
import com.samsung.android.sdk.health.data.request.DataType.*
import java.time.*
import kotlinx.serialization.json.*

internal val Command.Wellness.begin get()=first.atStartOfDay(zone).toInstant()
internal val Command.Wellness.end get()=minOf(at.plusNanos(1),last.plusDays(1).atStartOfDay(zone).toInstant())
internal fun Command.Wellness.page(rows:List<JsonObject>)=rowsOf(rows,offset=args.num("offset")?.toInt()?:0,paged=true)
// Materialize just the requested page, even for a long pulse history.
internal fun Command.Wellness.samplePage(samples:List<Sample>):JsonObject {
    val offset=(args.num("offset")?.toInt()?:0).coerceIn(0,samples.size)
    val until=minOf(samples.size,offset+250)
    return buildJsonObject {
        put("count",samples.size);put("offset",offset);put("truncated",until<samples.size)
        if(until<samples.size)put("nextOffset",until)
        put("rows",JsonArray(samples.subList(offset,until).map(Sample::json)))
    }
}
internal fun Command.Wellness.frame(source:String)=buildJsonObject {
    put("source",source);put("timeZone",zone.id);put("startDate",first.toString());put("endDate",last.toString())
}

internal suspend fun SamsungHealthManager.sensors(metric:String,start:Instant,end:Instant):SampleSet {
    val type=when(metric) {
        "bpm" -> DataTypes.HEART_RATE
        "spo2" -> DataTypes.BLOOD_OXYGEN
        else -> DataTypes.SKIN_TEMPERATURE
    }
    val rows=mutableListOf<Sample>()
    fun sample(at:Instant,n:Number?) {
        val value=n?.toDouble()?:return
        if(at<start || at>=end || !value.isFinite() || value<=0 || metric=="spo2" && value>100)return
        rows+=Sample(at,value,"Samsung Health")
    }
    val status=read(type) {
        // Include a leading day for series packets starting before the requested interval.
        var from=start.minus(Duration.ofDays(1))
        while(from<end) {
            val to=minOf(from.plus(Duration.ofDays(5)),end)
            for(p in points(type,from,to)) {
                when(metric) {
                    "bpm" -> {
                        val series=p.getValue(HeartRateType.SERIES_DATA)
                        if(series.isNullOrEmpty()) sample(p.startTime,p.getValue(HeartRateType.HEART_RATE))
                        else series.forEach{sample(it.startTime,it.heartRate)}
                    }
                    "spo2" -> {
                        val series=p.getValue(BloodOxygenType.SERIES_DATA)
                        if(series.isNullOrEmpty()) sample(p.startTime,p.getValue(BloodOxygenType.OXYGEN_SATURATION))
                        else series.forEach{sample(it.startTime,it.oxygenSaturation)}
                    }
                    else -> {
                        val series=p.getValue(SkinTemperatureType.SERIES_DATA)
                        if(series.isNullOrEmpty())sample(p.startTime,p.getValue(SkinTemperatureType.SKIN_TEMPERATURE))
                        else series.forEach{sample(it.startTime,it.skinTemperature)}
                    }
                }
            }
            from=to
        }
        JsonObject(emptyMap())
    }
    if("error" in status)rows.clear()
    rows.sortWith(sampleOrder)
    val unique=rows.filterIndexed{ i,row-> i==0 || row!=rows[i-1] }
    return SampleSet(unique,status.stateOf(unique.size))
}

internal data class SleepSpan(val start:Instant,val end:Instant,val date:LocalDate,val record:JsonObject)
internal fun mainSleeps(data:JsonObject,q:Command.Wellness):List<SleepSpan> =
    data.objects("records").mapNotNull { r->
        val start=r.str("bedtime")?.let{OffsetDateTime.parse(it).toInstant()} ?: return@mapNotNull null
        val end=r.str("wakeTime")?.let{OffsetDateTime.parse(it).toInstant()} ?: return@mapNotNull null
        if(start>=end || end>q.at || end<q.begin || end>=q.end || start<q.begin.minus(Duration.ofHours(26)))null
        else SleepSpan(start,end,end.atZone(q.zone).toLocalDate(),r)
    }.sortedWith(compareByDescending<SleepSpan>{Duration.between(it.start,it.end)}.thenBy{it.start}.thenBy{it.record.toString()})
        .distinctBy{it.date}.sortedBy{it.date}

internal fun nightRow(span:SleepSpan,series:Map<String,SampleSet>,onlyPulse:Boolean):JsonObject=buildJsonObject {
    put("date",span.date.toString());put("bedtime",span.record.str("bedtime"));put("wakeTime",span.record.str("wakeTime"))
    if(!onlyPulse) {
        val minutes=span.record.num("durationMinutes")
        if(minutes!=null && minutes>0 && minutes<=Duration.between(span.start,span.end).toMinutes())put("minutes",minutes)
        span.record.num("sleepScore")?.let{put("sleepScore",it)}
        (span.record["stageMinutes"] as? JsonObject)?.takeIf{it.isNotEmpty()}?.let{put("stageMinutes",it)}
    }
    for((key,set) in series) {
        val groups=set.samples.asSequence().filter{it.at>=span.start && it.at<span.end}.groupBy{it.source}
        // Do not pool different Health Connect contributors or replace resting HR with sleeping HR.
        val origin=when {
            samsungOrigin in groups -> samsungOrigin
            groups.size==1 -> groups.keys.single()
            groups.isEmpty() -> continue
            else -> {put(key+"Status","multiple sources");continue}
        }
        val values=groups.getValue(origin).map{it.value}
        val field=when(key){
            "hrv" -> "hrvMs";"restingHeartRate" -> "restingBpm";"respiratoryRate" -> "breathsPerMin";else -> key
        }
        val prefix=when(key){"restingHeartRate"->"resting";"skinC"->"skin";else->key}
        put(prefix+"Source",origin);put(prefix+"Count",values.size)
        put(field,round2(if(key=="bpm") values.average() else median(values)!!))
        if(key=="bpm"){put("minBpm",values.min());put("maxBpm",values.max())}
    }
}
internal suspend fun BridgeApp.nightly(q:Command.Wellness,sources:MutableMap<String,JsonElement>):List<JsonObject> {
    val sleep=samsung.sleep(q.first,q.last.plusDays(1),q.zone)
    val spans=mainSleeps(sleep,q)
    sources["sleep"]=JsonPrimitive(sleep.stateOf(spans.size))
    if(spans.isEmpty())return emptyList()
    val onlyPulse=q.tool=="get_nightly_heart_rate"
    val start=spans.minOf{it.start}
    val end=spans.maxOf{it.end}
    val samples=linkedMapOf("bpm" to samsung.sensors("bpm",start,end))
    if(!onlyPulse) {
        for(metric in listOf("skinC","spo2"))samples[metric]=samsung.sensors(metric,start,end)
        for(key in vitalPermissions.keys)samples[key]=connect.vitals(key,start,end)
    }
    val nights=spans.map{nightRow(it,samples,onlyPulse)}
    for((key,set) in samples) {
        val state=if(set.samples.isNotEmpty() && spans.none{span->set.samples.any{it.at>=span.start && it.at<span.end}})
            "outside sleep" else set.state
        sources[key]=JsonPrimitive(state)
    }
    return nights
}

// Summarize the full window before pagination. A missing measurement never contributes a zero load.
internal fun trainingSummary(rows:List<JsonObject>) = buildJsonObject {
    val minutes=round2(rows.sumOf{it.num("minutes") ?: 0.0})
    // Never let rounding tolerance in one workout cancel another workout's gap.
    val covered=round2(rows.sumOf{minOf(it.num("coveredMinutes") ?: 0.0,it.num("minutes") ?: 0.0)})
    val gap=rows.any{(it.num("coveredMinutes") ?: 0.0)<(it.num("minutes") ?: 0.0)}
    val zones=rows.mapNotNull{it.num("zoneLoad")}
    val effort=rows.mapNotNull{it.num("rpeLoad")}
    put("sessions",rows.size)
    put("minutes",minutes)
    put("coveredMinutes",covered)
    put("zoneSessions",zones.size)
    put("ratedSessions",effort.size)
    put("zoneLoad",zones.takeIf{it.isNotEmpty()}?.let{round2(it.sum())})
    put("rpeLoad",effort.takeIf{it.isNotEmpty()}?.let{round2(it.sum())})
    put("status",when {
        rows.isEmpty() -> "no_completed_sessions"
        zones.isEmpty() -> "no_usable_pulse"
        zones.size<rows.size || gap -> "partial"
        else -> "covered"
    })
}

internal suspend fun SamsungHealthManager.training(q:Command.Wellness,logs:JsonObject):JsonObject=read(DataTypes.EXERCISE){
    val start=q.args.str("start")?.let{OffsetDateTime.parse(it).toInstant()}
    val sessions=points(DataTypes.EXERCISE,q.begin.minus(Duration.ofDays(1)),q.end)
        .flatMap{it.getValue(ExerciseType.SESSIONS).orEmpty()}
        .filter{it.startTime>=q.begin && it.startTime<q.end && it.endTime<=q.at &&
            it.endTime>it.startTime && (start==null || it.startTime==start)}
        .sortedWith(compareBy({it.startTime},{it.endTime},{it.exerciseType.name}))
    if(start!=null && sessions.size!=1)throw BridgeFailure("WORKOUT_MISSING","Provide the exact start of one completed Samsung workout.")
    if(q.tool=="get_workout_time_series") {
        val s=sessions.single()
        val rows=s.log.orEmpty().filter{it.timestamp>=s.startTime && it.timestamp<=s.endTime}.sortedBy{it.timestamp}.map {item->
            buildJsonObject {
                put("time",item.timestamp.toString())
                item.heartRate?.takeIf{it.isFinite() && it>0}?.let{put("bpm",it)}
                item.speed?.takeIf{it.isFinite() && it>=0}?.let{put("speedMps",it)}
                item.cadence?.takeIf{it.isFinite() && it>=0}?.let{put("cadence",it)}
                item.power?.takeIf{it.isFinite()}?.let{put("powerW",it)}
            }
        }.filter{it.size>1}
        JsonObject(q.page(rows)+mapOf("start" to JsonPrimitive(s.startTime.toString()),"sport" to JsonPrimitive(s.exerciseType.name)))
    } else {
        val rows=sessions.map { s->
            val seconds=s.duration.toMillis()/1000.0
            val effort=observation(logs,"rpe/"+s.startTime,q.at)?.num("rpe")
            val hr=s.log.orEmpty().filter{it.timestamp>=s.startTime && it.timestamp<=s.endTime}
                .mapNotNull{item->item.heartRate?.let{item.timestamp to it.toDouble()}}
            val load=zoneLoad(hr,q.args.zones())
            buildJsonObject {
                put("date",s.startTime.atZone(q.zone).toLocalDate().toString());put("start",s.startTime.toString())
                put("sport",s.exerciseType.name);put("minutes",round2(seconds/60))
                s.meanHeartRate?.takeIf{it.isFinite() && it>0}?.let{put("averageBpm",it)}
                if(effort!=null && seconds>0){put("rpe",effort);put("rpeLoad",round2(effort*seconds/60))}
                if(q.tool=="get_training_sessions" && load.isEmpty())put("coverageStatus","No usable pulse pairs within 60 seconds")
                else if((load.num("coveredMinutes")?:0.0)<=seconds/60+0.01)load.forEach{(k,v)->put(k,v)}
                else put("coverageStatus","sample coverage exceeds active duration")
            }
        }
        buildJsonObject {
            put("rows",JsonArray(rows))
            if(q.tool=="get_training_sessions")put("summary",trainingSummary(rows))
            put("zoneBpm",JsonArray(q.args.zones().map(::JsonPrimitive)))
            put("note","Weights 1–5 per sampled zone minute, gaps over 60 s excluded. Effort load is RPE × active minutes. Separate estimates.")
        }
    }
}
