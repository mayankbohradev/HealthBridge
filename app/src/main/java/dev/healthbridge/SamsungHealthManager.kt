package dev.healthbridge

import android.app.Activity
import android.content.Context
import com.samsung.android.sdk.health.data.HealthDataService
import com.samsung.android.sdk.health.data.data.HealthDataPoint
import com.samsung.android.sdk.health.data.error.ErrorCode
import com.samsung.android.sdk.health.data.error.HealthDataException
import com.samsung.android.sdk.health.data.permission.AccessType
import com.samsung.android.sdk.health.data.permission.Permission
import com.samsung.android.sdk.health.data.request.*
import com.samsung.android.sdk.health.data.request.DataType.*
import java.time.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal typealias TimedType = DataType.Readable<HealthDataPoint, ReadDataRequest.DualTimeBuilder<HealthDataPoint>>

internal fun readStatus(granted: Int, required: Int, nutrition: Boolean): String = when {
    granted == required -> if (nutrition) "Granted" else "Tools ready"
    granted == 0 -> "Not granted"
    else -> "$granted of $required"
}

internal class SamsungHealthManager(context: Context) {
    internal val store by lazy { HealthDataService.getStore(context.applicationContext) }
    private val permissions by lazy {
        samsungTypes.values.mapTo(mutableSetOf()) { Permission.of(it, AccessType.READ) }
    }
    private val standard by lazy {
        samsungTypes.filterKeys { it !in optionalAccess }.values.mapTo(mutableSetOf()) { Permission.of(it, AccessType.READ) }
    }
    suspend fun requestOptional(activity: Activity, ids:Set<String>) = withContext(Dispatchers.Main.immediate) {
        require(optionalAccess.containsAll(ids))
        val chosen = ids.mapTo(mutableSetOf()) { Permission.of(samsungTypes.getValue(it), AccessType.READ) }
        samsung { store.requestPermissions(chosen,activity) }
    }
    suspend fun grants() = samsung { store.getGrantedPermissions(permissions) }

    private suspend fun <T> samsung(action: suspend () -> T): T = try {
        action()
    } catch (e: HealthDataException) {
        val hint = when (e.errorCode) {
            ErrorCode.ERR_INVALID_CALLER, ErrorCode.ERR_ACCESS_CONTROL ->
                "Enable Developer Mode for Data Read in Samsung Health, then grant read access again."
            ErrorCode.ERR_NO_USER_PERMISSION -> "Grant Samsung Health read access in HealthBridge."
            ErrorCode.ERR_OLD_VERSION_PLATFORM -> "Update Samsung Health, then retry."
            ErrorCode.ERR_PLATFORM_NOT_INSTALLED, ErrorCode.ERR_PLATFORM_DISABLED, ErrorCode.ERR_PLATFORM_NOT_INITIALIZED ->
                "Install or enable Samsung Health and finish its setup."
            else -> "Open Samsung Health and retry. Check Developer Mode for Data Read and permissions."
        }
        throw BridgeFailure("SAMSUNG_${e.errorCode}", hint)
    }

    suspend fun status(): String = withContext(Dispatchers.IO) {
        samsung {
            val allowed = grants()
            val count = standard.count { it in allowed }
            when (count) {
                0 -> "Not granted"
                standard.size -> "Granted"
                else -> "$count of ${standard.size}"
            }
        }
    }

    suspend fun request(activity: Activity) = withContext(Dispatchers.Main.immediate) {
        samsung { store.requestPermissions(standard, activity) }
    }

    internal suspend fun read(type: DataType, block: suspend () -> JsonObject): JsonObject = section {
        samsung {
            val permission = Permission.of(type, AccessType.READ)
            if (permission !in store.getGrantedPermissions(setOf(permission))) {
                throw BridgeFailure("SAMSUNG_PERMISSION", "Grant Samsung Health read access for ${type.name} in HealthBridge.")
            }
            block()
        }
    }

    internal suspend fun points(type: TimedType, start: Instant, end: Instant, limit: Int? = null): List<HealthDataPoint> {
        val rows = mutableListOf<HealthDataPoint>()
        var token: String? = null
        do {
            val request = type.readDataRequestBuilder
                .setInstantTimeFilter(InstantTimeFilter.of(start, end))
                .setOrdering(Ordering.DESC)
            limit?.let { request.setLimit(it) }
            token?.let { request.setPageToken(it) }
            val page = store.readData(request.build())
            rows.addAll(page.dataList)
            token = page.pageToken
        } while (!token.isNullOrEmpty() && (limit == null || rows.size < limit))
        return if (limit == null) rows else rows.take(limit)
    }

    internal suspend fun energy(start: LocalDate, until: LocalDate) = read(DataTypes.ENERGY_SCORE) {
        var token: String? = null
        val scores = mutableListOf<JsonObject>()
        do {
            val request = DataTypes.ENERGY_SCORE.readDataRequestBuilder
                .setLocalDateFilter(LocalDateFilter.of(start, until, true, false))
            token?.let { request.setPageToken(it) }
            val page = store.readData(request.build())
            page.dataList.forEach { point ->
                scores += buildJsonObject {
                    put("date", point.getStartLocalDateTime().toLocalDate().toString())
                    put("score", point.getValue(EnergyScoreType.ENERGY_SCORE))
                }
            }
            token = page.pageToken
        } while (!token.isNullOrEmpty())
        buildJsonObject { put("daily", JsonArray(scores)) }
    }

    internal suspend fun sleep(first: LocalDate, until: LocalDate, zone: ZoneId) = read(DataTypes.SLEEP) {
        // Fetch the previous evening, then assign an overnight record to its wake date.
        val rows = points(DataTypes.SLEEP, first.minusDays(1).atStartOfDay(zone).toInstant(),
            until.atStartOfDay(zone).toInstant()).filter {
            val day = it.endTime?.atZone(zone)?.toLocalDate()
            day != null && day >= first && day < until
        }
        sleepJson(rows, zone)
    }

    private suspend fun heart(start: Instant, end: Instant) = read(DataTypes.HEART_RATE) {
        val samples = Samples("bpm")
        for (point in points(DataTypes.HEART_RATE, start, end)) {
            val series = point.getValue(HeartRateType.SERIES_DATA)
            if (series.isNullOrEmpty()) {
                samples.add(point.getValue(HeartRateType.HEART_RATE), point.getValue(HeartRateType.MIN_HEART_RATE),
                    point.getValue(HeartRateType.MAX_HEART_RATE), point.startTime)
            } else series.filter { it.startTime >= start && it.startTime < end }
                .forEach { samples.add(it.heartRate, it.min, it.max, it.startTime) }
        }
        samples.json()
    }

    private suspend fun oxygen(start: Instant, end: Instant) = read(DataTypes.BLOOD_OXYGEN) {
        val samples = Samples("percent")
        for (point in points(DataTypes.BLOOD_OXYGEN, start, end)) {
            val series = point.getValue(BloodOxygenType.SERIES_DATA)
            if (series.isNullOrEmpty()) {
                samples.add(point.getValue(BloodOxygenType.OXYGEN_SATURATION),
                    point.getValue(BloodOxygenType.MIN_OXYGEN_SATURATION),
                    point.getValue(BloodOxygenType.MAX_OXYGEN_SATURATION), point.startTime)
            } else series.filter { it.startTime >= start && it.startTime < end }
                .forEach { samples.add(it.oxygenSaturation, it.min, it.max, it.startTime) }
        }
        samples.json()
    }

    private suspend fun temperature(start: Instant, end: Instant, zone: ZoneId) = read(DataTypes.SKIN_TEMPERATURE) {
        val days = sortedMapOf<LocalDate, Samples>()
        fun sample(time: Instant, value: Float?, min: Float?, max: Float?) {
            if (time >= start && time < end) {
                days.getOrPut(time.atZone(zone).toLocalDate()) { Samples("C") }.add(value, min, max, time)
            }
        }
        for (point in points(DataTypes.SKIN_TEMPERATURE, start, end)) {
            val series = point.getValue(SkinTemperatureType.SERIES_DATA)
            if (series.isNullOrEmpty()) {
                sample(point.startTime, point.getValue(SkinTemperatureType.SKIN_TEMPERATURE),
                    point.getValue(SkinTemperatureType.MIN_SKIN_TEMPERATURE), point.getValue(SkinTemperatureType.MAX_SKIN_TEMPERATURE))
            } else series.forEach { sample(it.startTime, it.skinTemperature, it.min, it.max) }
        }
        buildJsonObject { days.forEach { (date, samples) -> put(date.toString(), samples.json()) } }
    }

    suspend fun daily(day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): JsonObject = withContext(Dispatchers.IO) {
        val (start, end) = dayWindow(day, zone)
        val filter = LocalTimeFilter.of(day.atStartOfDay(), day.plusDays(1).atStartOfDay())
        val steps = read(DataTypes.STEPS) {
            val request = StepsType.TOTAL.requestBuilder.setLocalTimeFilter(filter).build()
            val value = store.aggregateData(request).dataList.firstOrNull()?.value
            buildJsonObject { put("total", value) }
        }
        val calories = read(DataTypes.ACTIVITY_SUMMARY) {
            val request = ActivitySummaryType.TOTAL_ACTIVE_CALORIES_BURNED.requestBuilder.setLocalTimeFilter(filter).build()
            val value = store.aggregateData(request).dataList.firstOrNull()?.value
            buildJsonObject { put("kcal", value) }
        }
        buildJsonObject {
            put("steps", steps)
            put("activeCalories", calories)
            put("sleep", sleep(day, day.plusDays(1), zone))
            put("heartRate", heart(start, end))
            put("energyScore", energy(day, day.plusDays(1)))
        }
    }

    suspend fun query(command: Command.Query): JsonObject = withContext(Dispatchers.IO) {
        val now = ZonedDateTime.now()
        val end = now.toInstant()
        val zone = now.zone
        val until = now.toLocalDate().plusDays(1)
        val first = until.minusDays(command.count.toLong())
        val start = first.atStartOfDay(zone).toInstant()
        when (command.tool) {
            "get_sleep_analysis" -> buildJsonObject {
                put("sleep", sleep(first, until, zone))
                put("skinTemperatureByDate", temperature(start, end, zone))
            }
            "get_workouts" -> read(DataTypes.EXERCISE) {
                JsonObject(workoutJson(points(DataTypes.EXERCISE, start, end)) + ("timeZone" to JsonPrimitive(zone.id)))
            }
            "get_body_composition" -> read(DataTypes.BODY_COMPOSITION) {
                compositionJson(points(DataTypes.BODY_COMPOSITION, Instant.EPOCH, end, command.count))
            }
            "get_vitals_snapshot" -> {
                val since = now.minusHours(command.count.toLong())
                buildJsonObject {
                    put("since", since.toInstant().toString())
                    put("heartRate", heart(since.toInstant(), end))
                    put("bloodOxygen", oxygen(since.toInstant(), end))
                    put("energyScore", energy(since.toLocalDate(), until))
                }
            }
            else -> throw BridgeFailure("UNKNOWN_TOOL", "Unknown query.")
        }
    }
}
