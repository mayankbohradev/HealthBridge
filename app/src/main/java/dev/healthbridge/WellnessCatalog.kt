package dev.healthbridge

import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import java.time.*
import kotlinx.serialization.json.*

internal fun isReadTool(name:String) = name.startsWith("get_") || name=="compute_wellness_report" || name=="simulate_caffeine_intake"
internal fun JsonObject.str(key:String) = (this[key] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.num(key:String) = (this[key] as? JsonPrimitive)?.doubleOrNull?.takeIf(Double::isFinite)
internal fun JsonObject.objects(key:String) = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
internal val defaultZones=listOf(110,130,150,170)
internal fun JsonObject.zones()=(this["zone_bpm"] as? JsonArray)?.map{it.jsonPrimitive.int} ?: defaultZones

private fun field(text:String,type:String="string",min:Int?=null,max:Int?=null)=buildJsonObject{
    put("type",type);put("description",text)
    min?.let { put("minimum",it) };max?.let { put("maximum",it) }
}
private val fields by lazy { mapOf(
    "date" to field("Local YYYY-MM-DD through today."),
    "days" to field("Inclusive local days ending on date, default 7.","integer",1,28),
    "offset" to field("Zero based. Pass nextOffset for more rows with the same filters.","integer",0,10000000),
    "start" to field("Exact session start returned by get_workouts, including UTC offset."),
    "time" to field("ISO 8601 timestamp with offset. Future times are allowed only in a simulation."),
    "mg" to field("Caffeine per serving in mg. A simulation uses a hypothetical dose. Only log confirmed standalone doses.","number",0,5000),
    "morning_delay_minutes" to field("Optional personal preference for minutes to wait after waking. No automatic delay.","integer",0,360),
    "name" to field("Unique beverage name, up to 80 characters. Reusing a name replaces its recipe."),
    "serving_ml" to field("Volume in ml for the specified amount of caffeine.","number",1,5000),
    "recipe" to field("Preparation details for your reference, up to 200 characters."),
    "estimated" to field("True for an estimated amount (default). False only for a known amount.","boolean"),
    "clear" to field("True to remove a previous caffeine-free confirmation. No doses are deleted.","boolean"),
    "rpe" to field("User reported session effort on a 0 to 10 scale.","number",0,10),
    "daylight_minutes" to field("Self-reported minutes outdoors in daylight.","integer",0,1440),
    "stress" to field("1 very low to 5 very high.","integer",1,5),
    "fatigue" to field("1 very low to 5 very high.","integer",1,5),
    "soreness" to field("1 very low to 5 very high.","integer",1,5),
    "sleep_quality" to field("1 very poor to 5 very good.","integer",1,5),
    "report_id" to field("Exact 64 character reportId from compute_wellness_report."),
    "as_of" to field("ISO 8601 with offset, default now on phone. Use the same instant for replay."),
    "bedtime" to field("Optional phone-local HH:mm overriding the Samsung bedtime goal for this calculation."),
    "wake_time" to field("Optional phone-local HH:mm overriding the Samsung wake goal for this calculation."),
    "target_minutes" to field("Sleep duration target in minutes, default 450.","integer",60,900),
    "opportunity_minutes" to field("Time available for sleep in minutes, default 450.","integer",60,900),
    "cutoff_hours" to field("Illustrative hours before bedtime, default 9.","integer",0,23),
    "half_life_hours" to field("Illustrative elimination half-life in hours, default 5.","number",1,12),
    "zone_bpm" to buildJsonObject {
        put("type","array");put("minItems",4);put("maxItems",4)
        put("description","Four increasing inclusive lower limits for zones 2–5. Illustrative defaults 110, 130, 150 and 170 bpm.")
        put("items",field("bpm","integer",1,300))
    }
) }
private fun wellnessDef(name:String,description:String,keys:String,required:String="")=Definition(name,description,
    ToolSchema(properties=buildJsonObject { keys.split(" ").filter(String::isNotBlank).forEach{ put(it,fields.getValue(it)) } },
        required=required.split(" ").filter(String::isNotBlank)))
private const val reportKeys="as_of bedtime wake_time target_minutes opportunity_minutes cutoff_hours half_life_hours zone_bpm"
private const val timingKeys="as_of bedtime wake_time"
private const val exposureKeys="$timingKeys half_life_hours cutoff_hours"
internal val caffeineInsightNames=setOf(
    "get_caffeine_window",
    "get_caffeine_remaining",
    "simulate_caffeine_intake",
    "get_caffeine_timeline",
    "get_caffeine_sleep_analysis",
    "get_caffeine_sensitivity",
    "get_circadian_schedule",
    "get_caffeine_data_quality",
    "get_prediction_accuracy"
)
internal val wellnessTools=listOf(
    wellnessDef("get_caffeine_window","Show goal, forecast and personalized caffeine cutoffs for one additional serving (mg, default 100). Use the personalized result for planning. Show learning status, uncertainty and any closed window. Never prescribe a safe dose.","$exposureKeys mg morning_delay_minutes"),
    wellnessDef("get_caffeine_remaining","Estimate caffeine remaining now and at bedtime for recorded doses over 48 hours. Return uncertainty and coverage. Missing intake is unknown.",exposureKeys),
    wellnessDef("simulate_caffeine_intake","Compare a proposed dose in mg with the current bedtime projection. Optional time from as_of through 24 hours later. This never logs a drink.","$exposureKeys mg time","mg"),
    wellnessDef("get_caffeine_timeline","Show a time series of estimated remaining caffeine from logged drinks. Explain gaps and ranges.",exposureKeys),
    wellnessDef("get_caffeine_sleep_analysis","Compare recent caffeine exposure and subsequent main sleep. Include only observed or confirmed caffeine-free days. Associations are exploratory.",exposureKeys),
    wellnessDef("get_caffeine_sensitivity","Review personal sleep associations when there is enough variation in caffeine exposure. Do not infer a metabolic half-life or a diagnosis.",exposureKeys),
    wellnessDef("get_circadian_schedule","Compare sleep goals and observed sleep timing. A schedule estimate cannot measure biological circadian phase.","$timingKeys morning_delay_minutes"),
    wellnessDef("get_caffeine_data_quality","Check coverage of doses, estimates, timing, confirmed caffeine-free days and sleep pairs. Missing logs do not imply abstinence.",exposureKeys),
    wellnessDef("get_bedtime_forecast","Show tonight’s recorded bedtime estimate, local time range, personalized preview and prior results by forecast time. Requires phone opt-in. Targets are goals. Keep the earlier caffeine cutoff.",""),
    wellnessDef("get_prediction_accuracy","Compare the original and cleaned bedtime backtests over up to 90 wake dates. Show separately how often recorded forecasts landed within 30 minutes at each stage. This does not validate caffeine metabolism.",timingKeys),
    wellnessDef("get_beverage_profiles","List the beverage recipes and caffeine serving amounts saved on this phone.",""),
    wellnessDef("save_beverage_profile","Request phone approval to save or replace a beverage by name for future meal logs. Supply mg for one serving. Estimates are labelled by default. No drink is logged.","name mg serving_ml recipe estimated","name mg"),
    wellnessDef("log_caffeine_free_day","Request phone approval to confirm a day with no caffeine. Today is provisional. Confirm again after midnight. Never infer from missing records. Set clear to undo a confirmation.","date clear","date"),
    wellnessDef("get_caffeine_events","Local caffeine and Health Connect Nutrition doses in mg. Show estimate ranges and approximate times. Do not add a meal dose twice.","date days offset"),
    wellnessDef("log_caffeine_event","Request phone approval for a confirmed dose on this device only. Same instant and dose deduplicate. Check get_caffeine_events first to avoid double logging.","time mg","time mg"),
    wellnessDef("get_nightly_vitals","Vitals during the longest completed sleep on each wake date. Samsung sleep HR, SpO2 and skin temperature plus available Health Connect RMSSD, resting HR and respiration. No imputation.","date days"),
    wellnessDef("get_wellness_snapshot","Normalized phone inputs for a deterministic report. Includes 29 wake dates, 48 hours of caffeine, check-ins, training and missing-source status. No report is saved.",reportKeys),
    wellnessDef("compute_wellness_report","Calculate a repeatable wellness summary with goal, forecast and personalized times in caffeineWindow.cutoffs. Cache an encrypted copy on the phone. Explain returned numbers unchanged, including gaps. Heuristics only. Never diagnose or advise a safe dose.",reportKeys),
    wellnessDef("get_wellness_report","Retrieve and verify a cached phone report by exact ID without fetching new sensor records. Compare its asOf and input hash before use.","report_id","report_id"),
    wellnessDef("log_daily_check_in","Ask for phone approval to save self-reported 1–5 ratings or daylight minutes locally for one date. Omitted fields stay unchanged. Supply at least one observation.","date fatigue soreness stress sleep_quality daylight_minutes","date"),
    wellnessDef("get_training_sessions","Samsung workout durations, sampled heart rate zone load and optional self-reported effort load. Use summary once across all pages. Check covered minutes. No completed sessions is distinct from a workout without usable pulse. Keep loads separate.","date days offset zone_bpm"),
    wellnessDef("get_light_exposure","Manual daylight minutes from confirmed HealthBridge daily check-ins only. No ambient sensor or weather estimates. Missing days are unknown.","date days"),
    wellnessDef("get_heart_rate_series","Samsung timestamped heart rate in bpm, sorted and paged. No interpolation. Choose a local date and follow nextOffset. Default one day.","date days offset"),
    wellnessDef("get_workout_time_series","Timestamped Samsung log for one workout. Returns available bpm, speed, cadence and power without route coordinates. Follow nextOffset for the full series.","start offset","start"),
    wellnessDef("get_nightly_heart_rate","Samsung pulse sample mean, range and count inside each longest sleep interval by wake date. This is separate from resting heart rate.","date days"),
    wellnessDef("get_hrv","Health Connect measured heart rate variability, RMSSD in ms by timestamp and source. Never derive from averaged bpm. Check access and coverage.","date days offset"),
    wellnessDef("get_resting_heart_rate","Health Connect resting HR records in bpm, by time and source. No substitution from Samsung nighttime or exercise heart rate.","date days offset"),
    wellnessDef("get_respiratory_rate","Health Connect respiratory samples in breaths per minute, by timestamp and source. Distinguish no records from missing permission.","date days offset"),
    wellnessDef("log_workout_rpe","Ask the phone owner to save or replace a confirmed 0–10 session effort locally. Use the exact start of a completed Samsung workout.","start rpe","start rpe")
)
internal val wellnessNames=wellnessTools.map{it.name}.toSet()

internal fun wellnessCommand(def:Definition,args:JsonObject,now:ZonedDateTime):Command.Wellness {
    require(args.keys.containsAll(def.schema.required.orEmpty())){"Missing required parameter."}
    for ((key,v) in args) {
        val spec=fields.getValue(key)
        val p=v as? JsonPrimitive
        when(spec.str("type")) {
            "array" -> {
                require(v is JsonArray && v.size==4 && v.all{it is JsonPrimitive && !it.isString && it.intOrNull in 1..300})
                require(args.zones().zipWithNext().all{it.first<it.second}){"Use four increasing zone thresholds."}
            }
            "boolean" -> require(p!=null && !p.isString && p.booleanOrNull!=null)
            "string" -> require(p!=null && p.isString && p.content.isNotBlank() &&
                p.content.length <= (if(key=="recipe") 200 else 80) && p.content.none { it.isISOControl() || Character.getType(it)==Character.FORMAT.toInt() })
            else -> require(p!=null && !p.isString && (spec.str("type")!="integer" || p.intOrNull!=null) &&
                p.doubleOrNull?.let{it in spec.num("minimum")!!..spec.num("maximum")!!}==true){"Invalid $key."}
        }
    }
    require(def.name in setOf("save_beverage_profile","get_caffeine_window") || args.num("mg")!=0.0){"Provide a positive confirmed dose."}
    if(def.name=="log_daily_check_in") require(args.size>1){"Include a rating or daylight minutes."}
    args.str("report_id")?.let{require(it.matches(Regex("[a-f0-9]{64}"))){"Invalid report ID."}}
    try {
        for(key in listOf("bedtime","wake_time")) args.str(key)?.let{require(it.length==5);LocalTime.parse(it)}
        fun time(key:String)=args.str(key)?.let{OffsetDateTime.parse(it).toInstant().also { t->
            require(t<=now.toInstant() && t>=Instant.parse("1970-01-01T00:00:00Z")){"Use a past timestamp including UTC offset."}
        }}
        val start=time("start")
        val at=time("as_of") ?: now.toInstant()
        if(def.name=="simulate_caffeine_intake") args.str("time")?.let {
            val whenProposed=OffsetDateTime.parse(it).toInstant()
            require(whenProposed>=at && whenProposed<=at.plus(Duration.ofHours(24))){"Choose a simulation within the next 24 hours."}
        } else time("time")
        val last=args.str("date")?.let(LocalDate::parse) ?: (start?:at).atZone(now.zone).toLocalDate()
        require(last<=now.toLocalDate() && last.year>=1970){"Use a past or current date."}
        val days=when(def.name) {
            "get_prediction_accuracy" -> 90
            in caffeineInsightNames -> 29
            "get_wellness_snapshot","compute_wellness_report" -> 29
            "get_workout_time_series","log_workout_rpe","log_daily_check_in","log_caffeine_free_day" -> 1
            else -> args.num("days")?.toInt() ?: if(def.name=="get_heart_rate_series") 1 else 7
        }
        return Command.Wellness(def.name,args,last.minusDays(days-1L),last,at,now.zone)
    } catch(_:DateTimeException){ throw IllegalArgumentException("Use YYYY-MM-DD, HH:mm or ISO timestamp with offset.") }
}
