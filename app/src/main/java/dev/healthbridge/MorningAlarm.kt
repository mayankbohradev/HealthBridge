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

// Always anchor to the local calendar. Adding 24 elapsed hours drifts at a DST change.
internal fun nextMorning(now: ZonedDateTime, catchUp: Boolean): ZonedDateTime {
    val morning = now.toLocalDate().atTime(forecastHours.getValue("morning"),0).atZone(now.zone)
    return when {
        now < morning -> morning
        catchUp && stageAt(now) == "morning" -> now.plusSeconds(3)
        else -> morning.plusDays(1)
    }
}

internal fun shouldArmMorning(serverRequested: Boolean, forecasts: Boolean) = serverRequested && forecasts

// Stop in the system's Active apps panel bypasses the notification's Stop intent.
internal fun userStoppedSinceStart(requestedAt: Long, userExit: Long?) =
    userExit != null && userExit >= requestedAt

internal object MorningAlarm {
    const val WAKE = "dev.healthbridge.MORNING"
    const val CHECK = "dev.healthbridge.TEST_MORNING"
    val testStatus = MutableStateFlow("")

    private fun prefs(c: Context) = c.getSharedPreferences("morning-alarm",Context.MODE_PRIVATE)
    private fun manager(c: Context) = c.getSystemService(AlarmManager::class.java)
    fun enabled(c: Context) = shouldArmMorning(prefs(c).getBoolean("server",false),bedtimeEnabled(c))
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

    // Distinct identities keep the one-time diagnostic from displacing tomorrow's alarm.
    private fun operation(c: Context, action: String) = PendingIntent.getForegroundService(
        c,0,Intent(c,McpForegroundService::class.java).setAction(action),PendingIntent.FLAG_IMMUTABLE
    )

    private fun schedule(c: Context, action: String, at: Long): Boolean {
        val alarms = manager(c)
        val pending = operation(c,action)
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
        if (!enabled(c)) {
            manager(c).cancel(operation(c,WAKE))
            manager(c).cancel(operation(c,CHECK))
            testStatus.value = ""
            return
        }
        val due = nextMorning(ZonedDateTime.now(),catchUp)
        schedule(c,WAKE,due.toInstant().toEpochMilli())
    }

    fun test(c: Context) {
        testStatus.value = when {
            !enabled(c) -> "Start the server and turn on daily forecasts."
            !schedule(c,CHECK,System.currentTimeMillis()+60_000L) -> "Allow alarms and reminders first."
            else -> "Test scheduled. Lock the phone for one minute. No prediction will be saved."
        }
    }
}

// Android clears alarms at reboot. Credential-protected data is available after first unlock.
class MorningAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // A clock or zone change can jump across 08:00. A duplicate wake is harmless.
        MorningAlarm.sync(context,catchUp = true)
        // Preserve the user's running server across an in-place upgrade. Re-arm first,
        // so a declined foreground start cannot remove the next morning's wake-up.
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED && Build.VERSION.SDK_INT >= 34 &&
            MorningAlarm.enabled(context) && MorningAlarm.exact(context)) {
            try {
                context.startForegroundService(Intent(context,McpForegroundService::class.java)
                    .setAction(MorningAlarm.WAKE))
            } catch (_: IllegalStateException) {
                // Background start restricted. Keep the alarm for the next eligible slot.
            } catch (_: SecurityException) {
                // Access changed after the check. Never bypass the platform restriction.
            }
        }
    }
}
