package dev.healthbridge

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Mass
import java.time.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal val mealCodes = mapOf(
    "breakfast" to MealType.MEAL_TYPE_BREAKFAST, "lunch" to MealType.MEAL_TYPE_LUNCH,
    "dinner" to MealType.MEAL_TYPE_DINNER, "snack" to MealType.MEAL_TYPE_SNACK, "unknown" to MealType.MEAL_TYPE_UNKNOWN
)

internal suspend fun afterInsert(recordId: String, refresh: suspend () -> JsonObject): JsonObject {
    val result = section { refresh() }
    return buildJsonObject {
        put("recordId", recordId)
        if ("error" in result) put("totalsError", result.getValue("error")) else {
            put("totals", result.getValue("totals"))
            put("incomplete", result.getValue("incomplete"))
            put("entryCount", result.getValue("entryCount"))
        }
    }
}

internal fun nutritionRecord(at: ZonedDateTime, mealType: String, food: String, calories: Double,
                             protein: Double, carbs: Double, fat: Double,
                             fiberGrams: Double? = null, sodiumMg: Double? = null): NutritionRecord {
    val start = at.toInstant()
    val end = start.plusSeconds(1)
    return NutritionRecord(
        startTime = start, endTime = end, startZoneOffset = at.offset, endZoneOffset = at.zone.rules.getOffset(end),
        metadata = Metadata.manualEntry(), name = food, mealType = mealCodes.getValue(mealType),
        energy = Energy.kilocalories(calories), protein = Mass.grams(protein),
        totalCarbohydrate = Mass.grams(carbs), totalFat = Mass.grams(fat),
        dietaryFiber = fiberGrams?.let { Mass.grams(it) },
        sodium = sodiumMg?.let { Mass.milligrams(it) }
    )
}

internal fun totals(rows:List<NutritionRecord>,preserveGaps:Boolean=false):JsonObject {
    val known=sums(uniqueFood(rows,"dev.healthbridge").entries,includeExtras=false)
    return if(preserveGaps)known else JsonObject(known.mapValues{if(it.value==JsonNull)JsonPrimitive(0.0) else it.value})
}

internal class HealthConnectNutritionManager(
    private val packageName: String,
    private val isAvailable: () -> Boolean,
    clientFactory: () -> HealthConnectClient
) {
    constructor(context: Context) : this(
        context.packageName,
        { HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE },
        { HealthConnectClient.getOrCreate(context) }
    )

    private val read = HealthPermission.getReadPermission(NutritionRecord::class)
    private val write = HealthPermission.getWritePermission(NutritionRecord::class)
    val permissions = setOf(read, write)
    val background = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
    internal val client by lazy(clientFactory)

    fun available() = isAvailable()
    fun hasRead(grants:Set<String>) = read in grants || vitalPermissions.values.any{it in grants}
    fun backgroundSupported() = available() && client.features.getFeatureStatus(
        HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND
    ) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE

    suspend fun granted() = client.permissionController.getGrantedPermissions()

    private suspend fun requireAccess(permission: String) {
        if (!available()) throw BridgeFailure("CONNECT_UNAVAILABLE", "Install or update Health Connect on the phone.")
        if (permission !in granted()) throw BridgeFailure("CONNECT_PERMISSION", "Grant Health Connect nutrition access in HealthBridge.")
    }

    internal suspend fun records(day: LocalDate, zone: ZoneId, last: LocalDate=day): List<NutritionRecord> {
        requireAccess(read)
        val start = dayWindow(day, zone).first
        val end = dayWindow(last, zone).second
        val rows = mutableListOf<NutritionRecord>()
        var token: String? = null
        do {
            val page = client.readRecords(ReadRecordsRequest(
                recordType = NutritionRecord::class, timeRangeFilter = TimeRangeFilter.between(start, end),
                pageToken = token
            ))
            rows += page.records.filter { it.startTime >= start && it.startTime < end }
            token = page.pageToken
        } while (!token.isNullOrEmpty())
        return rows.sortedBy { it.startTime }
    }

    suspend fun status() = section {
        if(!available()) throw BridgeFailure("CONNECT_UNAVAILABLE","Check Health Connect on the phone.")
        val grants = granted()
        buildJsonObject {
            put("readNutrition",read in grants);put("writeNutrition",write in grants)
            put("background",background in grants)
            vitalPermissions.forEach { (key,p) -> put(key,p in grants) }
        }
    }

    suspend fun intake(q:Command.Window,zone:ZoneId=q.zone,trends:Boolean=false):JsonObject {
        val rows=records(q.first,zone,q.last)
        return uniqueFood(rows,packageName,q.mealType?.let{mealCodes.getValue(it)})
            .summary(q.first,q.last,zone,packageName,q.mealType,trends,weekly=q.tool=="get_weekly_summary")
    }

    suspend fun trends(q:Command.Window)=intake(q,trends=true)

    suspend fun logNutrition(mealType: String, foodName: String, calories: Double, proteinGrams: Double,
                             carbsGrams: Double, fatGrams: Double, dateStr: String?,
                             beforeWrite: () -> Unit = {}, fiberGrams: Double? = null,
                             sodiumMg: Double? = null) = withContext(Dispatchers.IO) {
        requireAccess(write)
        val at = mealTime(dateStr, ZonedDateTime.now())
        val record = nutritionRecord(at, mealType, foodName, calories, proteinGrams, carbsGrams, fatGrams, fiberGrams, sodiumMg)
        ensureActive()
        beforeWrite()
        val id = client.insertRecords(listOf(record)).recordIdsList.single()
        val receipt=afterInsert(id) {
            val date=at.toLocalDate()
            intake(Command.Window("get_meal_diary",date,date),at.zone)
        }
        JsonObject(receipt + ("date" to JsonPrimitive(at.toLocalDate().toString())))
    }

    suspend fun getNutritionForDate(dateStr:String,preserveGaps:Boolean=true,mealType:String?=null) = withContext(Dispatchers.IO) {
        val date=LocalDate.parse(dateStr)
        val diary=intake(Command.Window("get_meal_diary",date,date,mealType=mealType))
        if(preserveGaps)diary else {
            val old=diary.getValue("totals").jsonObject.mapValues{if(it.value==JsonNull)JsonPrimitive(0.0) else it.value}
            JsonObject(diary+("totals" to JsonObject(old)))
        }
    }

    suspend fun deleteNutritionRecord(recordId: String, beforeWrite: () -> Unit = {}) = withContext(Dispatchers.IO) {
        requireAccess(write)
        ensureActive()
        beforeWrite()
        client.deleteRecords(NutritionRecord::class, recordIdsList = listOf(recordId), clientRecordIdsList = emptyList())
        // Health Connect returns Unit, including for a missing ID.
        buildJsonObject { put("recordId", recordId); put("deleteRequested", true) }
    }
}
