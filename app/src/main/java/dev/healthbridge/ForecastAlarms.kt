package dev.healthbridge

import android.app.AlarmManager
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.edit
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.MutableStateFlow

// Android compares PendingIntent actions, not extras. Preserve the old morning identity.
internal data class ForecastTrigger(val stage: String, val diagnostic: Boolean = false) {
    val action = "dev.healthbridge." + (if (diagnostic) "TEST_" else "") + stage.uppercase()
}
internal val dailyTriggers = forecastHours.keys.map { ForecastTrigger(it) }
internal val testTriggers = dailyTriggers.map { it.copy(diagnostic = true) }
internal val forecastTriggers = (dailyTriggers + testTriggers).associateBy { it.action }

// Android 10 and 11 may defer a second allow-while-idle alarm even at the same
// clock time. Reuse the original morning test alarm to run the entire batch there.
internal fun diagnosticGroups(sdk: Int): Map<ForecastTrigger,List<String>> =
    if (sdk < 31) mapOf(testTriggers.first() to forecastHours.keys.toList())
    else testTriggers.associateWith { listOf(it.stage) }

internal fun lockedTestSummary(sdk: Int, count: Int): String {
    val alarms = diagnosticGroups(sdk).size
    val delivery = if (alarms == 1) "1 alarm" else "$alarms alarms"
    return "While locked, the phone received $delivery and completed $count forecast checks."
}

// Each slot has its own next local date. Adding 24 elapsed hours drifts across DST.
internal fun forecastSchedule(now: ZonedDateTime, catchUp: Boolean = false): Map<ForecastTrigger,ZonedDateTime> {
    val current = if (catchUp) stageAt(now) else null
    val retry = now.plusSeconds(5)
    return dailyTriggers.associateWith { trigger ->
        if (trigger.stage == current && stageAt(retry) == current) return@associateWith retry
        val hour = forecastHours.getValue(trigger.stage)
        // A forward clock change can remove an entire forecast slot. Never roll it into another.
        generateSequence(now.toLocalDate()) { it.plusDays(1) }
            .map { it.atTime(hour,0) }
            .filter { now.zone.rules.getValidOffsets(it).isNotEmpty() }
            .map { it.atZone(now.zone) }
            .first { it > now }
    }
}

internal fun shouldArmForecasts(serverRequested: Boolean, forecasts: Boolean) = serverRequested && forecasts

// Stop in the system's Active apps panel bypasses the notification's Stop intent.
internal fun userStoppedSinceStart(requestedAt: Long, userExit: Long?) =
    userExit != null && userExit >= requestedAt

// One extra wake at most per failed slot in this service run. Awake retries
// reuse the same deadline. Leave room for the next regular alarm in idle mode.
internal class ForecastFallback {
    private var failure: ZonedDateTime? = null

    fun next(now: ZonedDateTime, due: ZonedDateTime, exact: Boolean, retry: Boolean): ZonedDateTime? {
        val stage = stageAt(now)
        if (retry && stage != null) {
            val first = failure
            if (first == null || first.zone != now.zone || first.toLocalDate() != now.toLocalDate() ||
                stageAt(first) != stage || now < first) failure = now
            val at = requireNotNull(failure).plusMinutes(10)
            if (at > now && at <= due.minusMinutes(10) && !crossedForecastSlot(now,at)) return at
        }
        return if (exact) null else due
    }
}

internal object ForecastAlarms {
    const val FALLBACK = "dev.healthbridge.FORECAST_FALLBACK"

    // This broadcast only nudges an existing worker. Never start a foreground
    // service from an inexact alarm.
    fun fallback(c: Context, at: ZonedDateTime?) {
        val operation = PendingIntent.getBroadcast(c,0,
            Intent(c,ForecastAlarmReceiver::class.java).setAction(FALLBACK),PendingIntent.FLAG_IMMUTABLE)
        try {
            if (at == null || !enabled(c)) manager(c).cancel(operation)
            else manager(c).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at.toInstant().toEpochMilli(),operation)
        } catch (_: SecurityException) {
            // A backup alarm is optional. The running timer remains available.
        } catch (_: IllegalStateException) {
            // The platform can limit the number of pending alarms.
        }
    }

    const val RESTORE = "dev.healthbridge.RESTORE_FORECASTS"
    const val BATCH = "diagnosticAt"
    val testStatus = MutableStateFlow("")

    private fun prefs(c: Context) = c.getSharedPreferences("morning-alarm",Context.MODE_PRIVATE)
    private fun manager(c: Context) = c.getSystemService(AlarmManager::class.java)
    fun enabled(c: Context) = shouldArmForecasts(prefs(c).getBoolean("server",false),bedtimeEnabled(c))
    fun exact(c: Context) = Build.VERSION.SDK_INT < 31 || manager(c).canScheduleExactAlarms()

    // Run once on cold process creation, before Android dispatches a service or receiver.
    fun honorSystemStop(c: Context) {
        // API 30–33 can also report a package update as a user stop. With no reliable
        // distinction, never restart a network listener on an ambiguous exit.
        if (Build.VERSION.SDK_INT < 30 || !prefs(c).getBoolean("server",false)) return
        val requestedAt = prefs(c).getLong("requestedAt",0L)
        val stopped = try {
            val history = c.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(c.packageName,0,16)
            val userExit = history.filter { it.reason == ApplicationExitInfo.REASON_USER_REQUESTED }
                .maxOfOrNull { it.timestamp }
            userStoppedSinceStart(requestedAt,userExit)
        } catch (_: RuntimeException) {
            true // If the stop history is unavailable, require a manual server start.
        }
        if (stopped) serverChanged(c,false)
    }

    private fun operation(c: Context, trigger: ForecastTrigger, at: Long = 0L): PendingIntent {
        val intent = Intent(c,McpForegroundService::class.java).setAction(trigger.action)
        if (trigger.diagnostic) intent.putExtra(BATCH,at)
        return PendingIntent.getForegroundService(c,0,intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun schedule(c: Context, trigger: ForecastTrigger, at: Long): Boolean {
        val alarms = manager(c)
        val pending = operation(c,trigger,at)
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pending)
                return true
            } catch (_: SecurityException) {
                // Access can change between the check and registration.
            }
        }
        // Inexact delivery cannot reliably start a foreground service in the background.
        // Without special access, only the already-running service may run the timer.
        alarms.cancel(pending)
        return false
    }

    fun serverChanged(c: Context, on: Boolean) {
        prefs(c).edit {
            putBoolean("server",on)
            if (on) putLong("requestedAt",System.currentTimeMillis())
        }
        sync(c)
    }

    fun sync(c: Context, catchUp: Boolean = false) {
        if (!enabled(c) || !exact(c)) {
            if (!enabled(c)) fallback(c,null)
            forecastTriggers.values.forEach { manager(c).cancel(operation(c,it)) }
            prefs(c).edit { remove(BATCH) }
            testStatus.value = ""
            return
        }
        for ((trigger,due) in forecastSchedule(ZonedDateTime.now(),catchUp)) {
            schedule(c,trigger,due.toInstant().toEpochMilli())
        }
    }

    // Keep diagnostic alarms separate from all daily alarms.
    fun test(c: Context) {
        if (!enabled(c) || !exact(c)) {
            testStatus.value = "Check the server, daily forecasts and alarm access."
            return
        }
        val at = System.currentTimeMillis()+60_000L
        prefs(c).edit {
            putLong(BATCH,at)
            testTriggers.forEach { remove("result/" + it.stage) }
        }
        val armed = diagnosticGroups(Build.VERSION.SDK_INT).keys.all { schedule(c,it,at) }
        if (!armed) {
            testTriggers.forEach { manager(c).cancel(operation(c,it)) }
            prefs(c).edit { remove(BATCH) }
        }
        testStatus.value = if (armed) "Lock the phone now. Tests start in one minute. Allow time for all six checks."
            else "Allow alarms and reminders first."
    }

    fun currentTest(c: Context, batch: Long) =
        batch > 0 && prefs(c).getLong(BATCH,0L) == batch && enabled(c) && exact(c)

    // Called on the service main thread. Keep only diagnostic state, never sensor data.
    fun testResult(c: Context, stage: String, batch: Long, passed: Boolean, locked: Boolean) {
        val state = prefs(c)
        if (!currentTest(c,batch)) return
        val outcome = when {
            !passed -> "failed"
            locked -> "locked"
            else -> "unlocked"
        }
        state.edit { putString("result/" + stage,outcome) }
        val results = testTriggers.mapNotNull { state.getString("result/" + it.stage,null) }
        val count = results.size
        val total = testTriggers.size
        testStatus.value = when {
            count < total -> "Checked $count of $total forecasts."
            "failed" in results -> "Passed " + results.count { it != "failed" } + " of $total. Check sleep access and history."
            "unlocked" in results -> "All $count forecasts passed. Lock the phone for the next test."
            else -> lockedTestSummary(Build.VERSION.SDK_INT,count)
        }
    }
}

// Android clears alarms at reboot. Credential-protected data is available after first unlock.
class ForecastAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val backup = intent.action == ForecastAlarms.FALLBACK
        if (!backup) ForecastAlarms.sync(context,catchUp = true)
        // Also interrupt an inexact wait: its previous absolute deadline can be
        // hours away after a clock or time-zone change. Recalculate in the worker.
        if (backup || intent.action == Intent.ACTION_TIME_CHANGED || intent.action == Intent.ACTION_TIMEZONE_CHANGED) {
            val app = context.applicationContext as BridgeApp
            if (ForecastAlarms.enabled(app) && app.state.value.phase in setOf(Phase.Online,Phase.Starting)) {
                app.bedtime.wake()
            }
            return
        }
        // Preserve the user's running server across an in-place upgrade. Re-arm first,
        // so a declined foreground start cannot remove the next wake-up.
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED && Build.VERSION.SDK_INT >= 34 &&
            ForecastAlarms.enabled(context) && ForecastAlarms.exact(context)) {
            try {
                context.startForegroundService(Intent(context,McpForegroundService::class.java)
                    .setAction(ForecastAlarms.RESTORE))
            } catch (_: IllegalStateException) {
                // Background start restricted. Keep the alarm for the next eligible slot.
            } catch (_: SecurityException) {
                // Access changed after the check. Never bypass the platform restriction.
            }
        }
    }
}
