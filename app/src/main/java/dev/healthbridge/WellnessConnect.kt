package dev.healthbridge

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal val vitalPermissions=linkedMapOf(
    "hrv" to HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class),
    "restingHeartRate" to HealthPermission.getReadPermission(RestingHeartRateRecord::class),
    "respiratoryRate" to HealthPermission.getReadPermission(RespiratoryRateRecord::class)
)
internal val vitalLabels=mapOf("hrv" to "HRV (RMSSD)","restingHeartRate" to "Resting heart rate","respiratoryRate" to "Respiratory rate")
internal val vitalKeys=mapOf("get_hrv" to "hrv","get_resting_heart_rate" to "restingHeartRate","get_respiratory_rate" to "respiratoryRate")
internal const val samsungOrigin="com.sec.android.app.shealth"
internal data class Sample(val at:Instant,val value:Double,val source:String) {
    fun json()=buildJsonObject { put("time",at.toString());put("value",value);put("source",source) }
}
internal val sampleOrder=compareBy<Sample>({it.at},{it.source},{it.value})
internal fun JsonObject.stateOf(count:Int):String =
    (this["error"] as? JsonObject)?.str("code") ?: if(count>0)"available" else "no records"
internal data class SampleSet(val samples:List<Sample>,val state:String)

internal suspend fun HealthConnectNutritionManager.vitals(key:String,start:Instant,end:Instant):SampleSet {
    val samples=mutableListOf<Sample>()
    val status=section {
        if(!available())throw BridgeFailure("CONNECT_UNAVAILABLE","Check Health Connect.")
        if(vitalPermissions.getValue(key) !in granted())throw BridgeFailure("CONNECT_PERMISSION","Review vital sign permissions.")
        val type:kotlin.reflect.KClass<out androidx.health.connect.client.records.Record> = when(key) {
            "hrv" -> HeartRateVariabilityRmssdRecord::class
            "restingHeartRate" -> RestingHeartRateRecord::class
            else -> RespiratoryRateRecord::class
        }
        var token:String?=null
        do {
            val page=client.readRecords(ReadRecordsRequest(recordType=type,timeRangeFilter=TimeRangeFilter.between(start,end),pageToken=token))
            for (r in page.records) {
                val (time,value)=when(r) {
                    is HeartRateVariabilityRmssdRecord -> r.time to r.heartRateVariabilityMillis
                    is RestingHeartRateRecord -> r.time to r.beatsPerMinute.toDouble()
                    is RespiratoryRateRecord -> r.time to r.rate
                    else -> continue
                }
                if(time>=start && time<end && value.isFinite() && value>0)
                    samples.add(Sample(time,value,r.metadata.dataOrigin.packageName))
            }
            token=page.pageToken
        }while(!token.isNullOrBlank())
        JsonObject(emptyMap())
    }
    if("error" in status)samples.clear()
    return SampleSet(samples.sortedWith(sampleOrder),status.stateOf(samples.size))
}

internal suspend fun HealthConnectNutritionManager.checkVitalCoverage()=withContext(Dispatchers.IO) {
    val end=Instant.now()
    vitalLabels.map{(key,label)->
        val records=vitals(key,end.minus(Duration.ofDays(28)),end)
        val samsung=records.samples.count{it.source==samsungOrigin}
        label+" · "+when(records.state) {
            "CONNECT_PERMISSION" -> "Permission off"
            "available","no records" -> "$samsung Samsung / "+records.samples.size+" total"
            else -> "Read unavailable"
        }
    }.joinToString("\n")
}
