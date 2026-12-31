package dev.healthbridge

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.sp
import java.time.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal fun WellnessStore.bedPlan(date: LocalDate): JsonObject =
    get("bed-plan")?.takeIf { it.str("date") == date.toString() }?.get("plan") as? JsonObject
        ?: JsonObject(emptyMap())

internal fun WellnessStore.saveBedPlan(date: LocalDate, plan: JsonObject) {
    saveForecastData("bed-plan",buildJsonObject {
        put("date",date.toString())
        put("plan",plan)
    })
}

private suspend fun BridgeApp.contextForForecast(
    now: ZonedDateTime, raw: List<JsonObject>, nights: List<JsonObject>, stage: String
): JsonObject {
    val day = now.toLocalDate()
    val zone = now.zone
    val at = now.toInstant()
    val logs = wellnessStore.logs()
    val q = Command.Wellness("get_bedtime_forecast", JsonObject(emptyMap()), day, day, at, zone)
    val signals = phoneBedtimeSignals(this,at,zone)
    val plan = wellnessStore.bedPlan(day)
    val checkIn = observation(logs,"day/"+day,at)
    val sources = linkedMapOf<String,JsonElement>()
    var lateMeal = false
    val doses = connect.caffeine(q,logs,at.minus(Duration.ofHours(48)),sources) { lateMeal = true }
    val goals = samsung.goals(Command.Window("get_sleep_goals",day,day))
    val goal = (goals["bedtime"] as? JsonObject)?.str("value")
    val caffeine = caffeineInsights("get_caffeine_remaining",buildJsonObject {
        put("zone",zone.id)
        put("asOf",at.toString())
        put("nights",JsonArray(nights))
        put("events",JsonArray(doses))
        put("sources",JsonObject(sources))
        put("settings",wellnessSettings(q,goal,null))
    },q.args)
    val exercise = if (forecastHours.getValue(stage) >= 18) samsung.training(q,logs).objects("rows") else emptyList()
    val evening = day.atTime(18,0).atZone(zone).toInstant()
    val lateMinutes = exercise.filter { OffsetDateTime.parse(it.str("start")).toInstant() >= evening }.sumOf { it.num("minutes") ?: 0.0 }
    val naps = raw.filter { row ->
        val start = row.str("bedtime")?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone) }.getOrNull() } ?: return@filter false
        val end = row.str("wakeTime")?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() } ?: return@filter false
        start.toLocalDate() == day && start.hour in 11..17 && end <= at && end > start.toInstant()
    }.distinctBy { it.str("bedtime") }.sumOf { it.num("durationMinutes") ?: 0.0 }
    return buildJsonObject {
        signals.forEach { (k,v) -> put(k,v) }
        plan.forEach { (k,v) -> put(k,v) }
        checkIn?.num("fatigue")?.let { put("fatigue",it) }
        checkIn?.num("stress")?.let { put("stress",it) }
        if (naps > 0) put("napMinutes",naps)
        if (lateMeal) put("lateMeal",true)
        if (lateMinutes > 0) put("lateWorkoutMinutes",lateMinutes)
        caffeine.num("bedtimeMg")?.let { put("bedtimeMg",it) }
    }
}

internal data class ForecastCheck(val passed: Boolean, val locked: Boolean)

// Each diagnostic gets its own read budget after it leaves the queue.
internal suspend fun Mutex.runForecastCheck(
    timeoutMillis: Long = 60_000L, isLocked: () -> Boolean,
    isCurrent: () -> Boolean = { true }, check: suspend () -> Boolean
): ForecastCheck {
    val queuedLocked = isLocked()
    return withLock {
        if (!isCurrent()) return@withLock ForecastCheck(false,false)
        val startedLocked = queuedLocked && isLocked()
        val passed = withTimeoutOrNull(timeoutMillis) { check() } == true
        ForecastCheck(passed,startedLocked && isLocked())
    }
}

internal class BedtimeCoordinator(private val app: BridgeApp) {
    private val lock = Mutex()
    // Diagnostic reads never write the journal. Keep them out of the scheduled writer's queue.
    private val diagnosticQueue = Mutex()
    private val alarm = Channel<Unit>(Channel.CONFLATED)
    private val wakeLock = ForecastWake(app.workPower)
    fun wake() {
        wakeLock.start()
        alarm.trySend(Unit)
    }

    // Use the production read and model path, without settling or saving any prediction.
    suspend fun testForecast(stage: String, batch: Long, isLocked: () -> Boolean): ForecastCheck =
        diagnosticQueue.runForecastCheck(isLocked = isLocked, isCurrent = { ForecastAlarms.currentTest(app,batch) }) {
            stage in forecastHours && bedtimeEnabled(app) && record(testStage = stage)
        }
    private val store get() = app.wellnessStore
    private fun rows() = store.get(forecastKey)?.objects("forecasts").orEmpty()
    private suspend fun sleepAccess() =
        (app.samsung.availability()["samsung"] as? JsonObject)?.str("sleep") == "true"

    internal fun scores(now: ZonedDateTime, nights: List<JsonObject>): JsonObject? {
        if (!bedtimeEnabled(app)) return null
        val saved = rows()
        return JsonObject(prospective(saved,now) + dailyReportForecasts(saved,nights,now))
    }

    // Only the foreground service records forecasts. Reads never create a scored prediction.
    suspend fun run(): Unit = bedtimeSettingChanges.collectLatest {
        if (!bedtimeEnabled(app)) return@collectLatest
        val fallback = ForecastFallback()
        var armed: ZonedDateTime? = null
        try {
            while (currentCoroutineContext().isActive && bedtimeEnabled(app)) {
                val started = ZonedDateTime.now()
                // Replace a consumed alarm before a slow provider read can outlast
                // the handoff lock. Leave an upcoming same-slot retry intact.
                if (!ForecastAlarms.exact(app) && (armed == null || armed <= started || armed.zone != started.zone)) {
                    armed = forecastSchedule(started).values.minOrNull()!!
                    ForecastAlarms.fallback(app,armed)
                }
                var retry = false
                var learningReady = false
                try {
                    retry = wakeLock.take().use {
                        withTimeoutOrNull(60_000L) { lock.withLock { record() } } != true
                    }
                    learningReady = withTimeoutOrNull(45_000L) { app.refreshCaffeineLearning(ZonedDateTime.now()) } == true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A permission or sync failure must never take the MCP server offline.
                    retry = true
                }
                val now = ZonedDateTime.now()
                // A slow read can straddle a forecast boundary. Handle the newly due
                // stage before replacing its alarm, even if Android delayed delivery.
                if (crossedForecastSlot(started,now)) continue
                val due = forecastSchedule(now).values.minOrNull()!!
                val exact = ForecastAlarms.exact(app)
                val wait = forecastDelayMillis(Duration.between(now,due).toMillis(),exact,retry,learningReady)
                val backup = fallback.next(now,due,exact,retry)
                if (backup != armed) {
                    ForecastAlarms.fallback(app,backup)
                    armed = backup
                }
                withTimeoutOrNull(wait) { alarm.receive() }
            }
        } finally {
            wakeLock.close()
            if (armed != null) ForecastAlarms.fallback(app,null)
        }
    }

    private suspend fun record(testStage: String? = null): Boolean {
        val now = ZonedDateTime.now()
        val test = testStage != null
        val stage = testStage ?: stageAt(now) ?: return true
        val before = rows()
        if (!test && before.any { it.forStage(now,stage) }) return true
        return app.workPower.during(ActiveWork.Forecast) { calculate(now,stage,before,test) }
    }

    private suspend fun calculate(
        now: ZonedDateTime, stage: String, before: List<JsonObject>, test: Boolean
    ): Boolean {
        if (!sleepAccess()) return false
        val day = now.toLocalDate()
        val sleep = app.samsung.sleep(day.minusDays(89),day.plusDays(1),now.zone)
        if ("error" in sleep) return false
        val raw = sleep.objects("records")
        val nights = classifiedSleeps(raw,now.zone,now.toInstant())
        val settled = if (test) before else settleForecasts(before,nights,now)
        val signals = app.contextForForecast(now,raw,nights,stage)
        val issue = ZonedDateTime.now()
        if (issue.zone != now.zone || day != issue.toLocalDate() || (!test && stageAt(issue) != stage) || issue < now) return false
        val row = forecastRow(buildJsonObject {
            put("nights",JsonArray(nights))
            put("zone",now.zone.id)
            put("asOf",issue.toInstant().toString())
            put("stage",stage)
            put("signals",signals)
        },settled)
        if (test) return row?.str("stage") == stage && bedtimeEnabled(app)
        val updated = if (row == null) settled else appendForecast(settled,row)
        currentCoroutineContext().ensureActive()
        if (updated != before && bedtimeEnabled(app)) {
            store.saveForecastData(forecastKey,buildJsonObject { put("forecasts",JsonArray(updated)) })
        }
        return row != null
    }

    suspend fun read(): JsonObject = withContext(Dispatchers.IO) {
        val now = ZonedDateTime.now()
        val stage = stageAt(now)
        val enabled = bedtimeEnabled(app)
        val allowed = enabled && sleepAccess()
        val history = if (allowed) rows() else emptyList()
        val row = stage?.let { name -> history.firstOrNull { it.forStage(now,name) } }
        buildJsonObject {
            put("source","HealthBridge")
            put("date",now.toLocalDate().toString())
            put("zone",now.zone.id)
            put("timeZone",now.zone.id)
            put("asOf",now.toInstant().toString())
            stage?.let { put("stage",it) }
            put("recorded",row != null)
            if (allowed) put("prospective",prospective(history,now))
            if (row == null) {
                put("status",when {
                    !enabled -> "disabled"
                    !allowed -> "permission"
                    else -> "waiting"
                })
                put("note",when {
                    !enabled -> "Turn on Daily bedtime forecasts in HealthBridge."
                    !allowed -> "Allow Samsung Health sleep reads on the phone."
                    stage == null -> "The first forecast starts at 08:00 local time."
                    else -> "Keep the server running. Forecasts need 10 qualifying nights in 28 days, including 3 in the last week."
                })
            } else {
                row.filterKeys { it !in setOf("origin","candidates","inputHash","actual","settledAt","excluded") }
                    .forEach { (k,v) -> put(k,v) }
                put("note","Saved at the displayed time. The range reflects past variation. The preview learns separately. Keep the earlier caffeine cutoff.")
            }
        }
    }
}

@Composable
internal fun BedtimeSummary(app: BridgeApp) {
    var revision by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<JsonObject?>(null) }
    LaunchedEffect(revision) {
        repeat(3) {
            data = section { app.bedtime.read() }
            if (data?.str("status") != "waiting") return@LaunchedEffect
            delay(2500)
        }
    }
    val result = data
    if (result?.str("status") == "estimated") {
        Text("Tonight  " + result.str("bedtime"),fontSize = 26.sp)
        Text("Personalized preview  " + result.str("personalizedBedtime"),fontSize = 16.sp)
        val scores = result["prospective"] as? JsonObject
        Text("Scored forecasts  " + (scores?.str("scored") ?: "0"),color = slate,fontSize = 14.sp)
    }
    Text(result?.str("note") ?: if (result == null) "Checking the forecast…" else "Check sleep access and try again.",
        color = slate,fontSize = 14.sp,lineHeight = 20.sp)
    TextButton(onClick = { revision++ }) { Text("Refresh forecast") }
}
