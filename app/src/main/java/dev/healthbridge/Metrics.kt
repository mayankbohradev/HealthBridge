package dev.healthbridge

import com.samsung.android.sdk.health.data.data.HealthDataPoint
import com.samsung.android.sdk.health.data.request.DataType.*
import java.time.*
import kotlinx.serialization.json.*

internal class Samples(private val unit: String) {
    private var count = 0
    private var total = 0.0
    private var low: Float? = null
    private var high: Float? = null
    private var latest: Float? = null
    private var timestamp: Instant? = null

    fun add(value: Float?, min: Float?, max: Float?, at: Instant? = null) {
        if (value != null && value.isFinite()) {
            total += value
            count++
            if (at != null && (timestamp == null || at > timestamp)) {
                latest = value
                timestamp = at
            }
        }
        listOfNotNull(value, min, max).filter { it.isFinite() }.forEach {
            low = minOf(low ?: it, it)
            high = maxOf(high ?: it, it)
        }
    }

    fun json() = buildJsonObject {
        put("unit", unit)
        put("samples", count)
        put("average", if (count == 0) null else total / count)
        put("min", low)
        put("max", high)
        put("latest", latest)
        put("latestTime", timestamp?.toString())
    }
}

internal fun stageMinutes(stages: List<Pair<String, Long>>): Map<String, Long> {
    if (stages.isEmpty()) return emptyMap()
    return listOf("LIGHT", "DEEP", "REM", "AWAKE", "UNDEFINED").associate { type ->
        type.lowercase() to stages.filter { it.first == type }.sumOf { it.second } / 60
    }
}

internal fun sleepJson(rows: List<HealthDataPoint>, zone: ZoneId) = buildJsonObject {
    val nights = rows.map { point ->
        val sessions = point.getValue(SleepType.SESSIONS).orEmpty()
        val duration = point.getValue(SleepType.DURATION)
            ?: sessions.takeIf { it.isNotEmpty() }?.let { Duration.ofSeconds(it.sumOf { s -> s.duration.seconds }) }
        val stages = sessions.flatMap { session ->
            session.stages.orEmpty().map { it.stage.name to Duration.between(it.startTime, it.endTime).seconds }
        }
        duration to buildJsonObject {
            put("bedtime", point.startTime.atZone(zone).toOffsetDateTime().toString())
            put("wakeTime", point.endTime?.atZone(zone)?.toOffsetDateTime()?.toString())
            put("durationMinutes", duration?.toMinutes())
            put("sleepScore", point.getValue(SleepType.SLEEP_SCORE))
            putJsonObject("stageMinutes") { stageMinutes(stages).forEach { (k, v) -> put(k, v) } }
        }
    }
    put("totalMinutes", nights.mapNotNull { it.first }.takeIf { it.isNotEmpty() }?.sumOf { it.seconds }?.div(60))
    put("records", JsonArray(nights.map { it.second }))
}

internal fun workoutJson(rows: List<HealthDataPoint>) = buildJsonObject {
    putJsonArray("workouts") {
        rows.forEach { row ->
            row.getValue(ExerciseType.SESSIONS).orEmpty().forEach { session ->
                addJsonObject {
                    put("type", session.customTitle ?: session.exerciseType.name)
                    put("start", session.startTime.toString())
                    put("end", session.endTime.toString())
                    put("durationSeconds", session.duration.seconds)
                    put("calories", session.calories)
                    put("distanceMeters", session.distance)
                    put("averageBpm", session.meanHeartRate)
                    put("minBpm", session.minHeartRate)
                    put("maxBpm", session.maxHeartRate)
                }
            }
        }
    }
}

internal fun compositionJson(rows: List<HealthDataPoint>) = buildJsonObject {
    putJsonArray("measurements") {
        rows.forEach { row ->
            addJsonObject {
                put("time", row.startTime.toString())
                put("weightKg", row.getValue(BodyCompositionType.WEIGHT))
                put("bodyFatPercent", row.getValue(BodyCompositionType.BODY_FAT))
                put("skeletalMuscleKg", row.getValue(BodyCompositionType.SKELETAL_MUSCLE_MASS))
                put("heightCm", row.getValue(BodyCompositionType.HEIGHT))
                put("bmi", row.getValue(BodyCompositionType.BODY_MASS_INDEX))
                put("bodyFatMassKg", row.getValue(BodyCompositionType.BODY_FAT_MASS))
                put("fatFreeMassKg", row.getValue(BodyCompositionType.FAT_FREE_MASS))
                put("fatFreePercent", row.getValue(BodyCompositionType.FAT_FREE))
                put("skeletalMusclePercent", row.getValue(BodyCompositionType.SKELETAL_MUSCLE))
                put("muscleMassKg", row.getValue(BodyCompositionType.MUSCLE_MASS))
                put("bodyWaterLiters", row.getValue(BodyCompositionType.TOTAL_BODY_WATER))
                put("bmrKcal", row.getValue(BodyCompositionType.BASAL_METABOLIC_RATE))
            }
        }
    }
}
