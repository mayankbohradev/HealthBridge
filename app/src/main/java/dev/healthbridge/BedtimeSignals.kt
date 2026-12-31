package dev.healthbridge

import androidx.core.content.edit
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageEventsQuery
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.Process
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*

internal val bedtimeSettingChanges = MutableStateFlow(0)

internal fun bedtimeEnabled(context: Context): Boolean =
    context.getSharedPreferences("bedtime", Context.MODE_PRIVATE).getBoolean("enabled", false)

internal fun setBedtimeEnabled(context: Context, enabled: Boolean) {
    context.getSharedPreferences("bedtime", Context.MODE_PRIVATE).edit { putBoolean("enabled", enabled) }
    ForecastAlarms.sync(context)
    bedtimeSettingChanges.update { it + 1 }
}

internal fun hasUsageAccess(context: Context): Boolean = try {
    context.getSystemService(AppOpsManager::class.java)?.checkOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
    ) == AppOpsManager.MODE_ALLOWED
} catch (_: RuntimeException) { false }

private const val MINUTE_MS = 60_000L

// Process just the event type and time in one pass. Never keep an event or inspect its package or extras.
internal class PhoneUseWindow(private val now: Long) {
    val start = now - 120 * MINUTE_MS
    private var lastInteraction: Long? = null
    private var lastTransition = start
    private var screenOn: Boolean? = null
    private var duration = 0L
    private var reliable = true

    fun accept(type: Int, time: Long) {
        if (time !in start..now) return
        when (type) {
            Event.DEVICE_SHUTDOWN, Event.DEVICE_STARTUP -> reliable = false
            Event.USER_INTERACTION -> lastInteraction = maxOf(lastInteraction ?: start, time)
            Event.SCREEN_INTERACTIVE, Event.SCREEN_NON_INTERACTIVE -> {
                val on = type == Event.SCREEN_INTERACTIVE
                if (time < lastTransition) reliable = false
                if (screenOn == on) return
                // A first screen-off transition closes an interval already open at the boundary.
                if (!on) duration += time - lastTransition
                lastTransition = time
                screenOn = on
            }
        }
    }

    fun summary(interactive: Boolean?) = buildJsonObject {
        // An empty result, a reboot or a mismatched final state is insufficient evidence for a total.
        if (reliable && screenOn != null && (interactive == null || screenOn == interactive)) {
            val total = duration + if (screenOn == true) now - lastTransition else 0L
            put("screenOnMinutesLast2h", (total / MINUTE_MS).toInt())
        }
        lastInteraction?.let { put("lastInteractionMinutesAgo", ((now - it) / MINUTE_MS).toInt()) }
    }
}

private fun usageSummary(context: Context, now: Long, interactive: Boolean?): JsonObject? {
    val service = context.getSystemService(UsageStatsManager::class.java) ?: return null
    val window = PhoneUseWindow(now)
    val events = if (Build.VERSION.SDK_INT >= 35) {
        service.queryEvents(UsageEventsQuery.Builder(window.start, now + 1).setEventTypes(
            Event.SCREEN_INTERACTIVE, Event.SCREEN_NON_INTERACTIVE, Event.USER_INTERACTION,
            Event.DEVICE_SHUTDOWN, Event.DEVICE_STARTUP
        ).build())
    } else service.queryEvents(window.start, now + 1)
    if (events == null) return null
    val event = Event()
    while (events.getNextEvent(event)) window.accept(event.eventType, event.timeStamp)
    return window.summary(interactive)
}

// A current snapshot only. Each optional Android service may be unavailable independently.
internal fun phoneBedtimeSignals(context: Context, at: Instant, zone: ZoneId): JsonObject {
    if (!bedtimeEnabled(context)) return JsonObject(emptyMap())
    val interactive = try { context.getSystemService(PowerManager::class.java)?.isInteractive }
        catch (_: RuntimeException) { null }
    val alarm = try { context.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime }
        catch (_: RuntimeException) { null }
    val access = hasUsageAccess(context)
    return buildJsonObject {
        put("usageAccess", access)
        interactive?.let { put("interactive", it) }
        alarm?.takeIf { it > at.toEpochMilli() }?.let {
            put("nextAlarm", Instant.ofEpochMilli(it).atZone(zone).toOffsetDateTime().toString())
        }
        if (access) {
            try { usageSummary(context, at.toEpochMilli(), interactive)?.forEach { (k, v) -> put(k, v) } }
            catch (_: RuntimeException) { /* The user may revoke usage access at any time. */ }
        }
    }
}

private val planClock = Regex("([01][0-9]|2[0-3]):?([0-5][0-9])")

internal fun validatedBedPlan(bed: String, wake: String, sleepiness: Int?, mode: Boolean?): JsonObject? {
    fun clock(text: String) = planClock.matchEntire(text.trim())?.let {
        "${it.groupValues[1]}:${it.groupValues[2]}"
    }
    val bedtime = if (bed.isBlank()) null else clock(bed) ?: return null
    val wakeTime = if (wake.isBlank()) null else clock(wake) ?: return null
    if (bedtime != null && (bedtime == wakeTime || bedtime.take(2).toInt() in 6..17)) return null
    if (wakeTime != null && wakeTime.take(2).toInt() !in 1..13) return null
    if (bedtime != null && wakeTime != null && bedtime < "06:00" && wakeTime <= bedtime) return null
    if (sleepiness != null && sleepiness !in 1..5) return null
    return buildJsonObject {
        bedtime?.let { put("plannedBedtime", it) }
        wakeTime?.let { put("plannedWake", it) }
        sleepiness?.let { put("sleepiness", it) }
        mode?.let { put("bedtimeMode", it) }
    }
}
