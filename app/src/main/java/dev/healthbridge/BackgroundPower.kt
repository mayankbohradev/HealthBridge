package dev.healthbridge

import android.content.Context
import android.os.PowerManager
import java.io.Closeable
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicReference

// Slightly longer than each operation's own timeout. No lock belongs to a
// listening socket, a pending approval, a retry delay or the foreground service.
internal enum class ActiveWork(val timeoutMillis: Long) {
    Handoff(10_000L), Request(45_000L), Forecast(65_000L), Learning(50_000L), Diagnostic(65_000L)
}

internal class WorkPower(private val acquire: (ActiveWork) -> Closeable) {
    constructor(context: Context) : this({ work ->
        val lock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"HealthBridge:" + work.name)
        // Each operation owns its lock. Automatic expiry may race the finally block.
        lock.setReferenceCounted(false)
        lock.acquire(work.timeoutMillis)
        Closeable { if (lock.isHeld) lock.release() }
    })

    fun handoff() = acquire(ActiveWork.Handoff)

    suspend fun <T> during(work: ActiveWork, block: suspend () -> T): T =
        acquire(work).use { block() }
}

// Exact alarms signal the channel independently. Keep the next due time as
// a fallback, and retain short retries for unavailable data or missing access.
internal fun forecastDelayMillis(
    untilDue: Long, exact: Boolean, retry: Boolean, learningReady: Boolean
): Long {
    val maxDelay = when {
        retry -> 300_000L
        !exact || !learningReady -> 900_000L
        else -> Long.MAX_VALUE
    }
    return untilDue.coerceIn(1_000L,maxDelay)
}

// A receiver must keep the CPU awake until the worker can take over.
// The channel conflates signals, so replace the pending lock rather than stacking them.
internal class ForecastWake(private val power: WorkPower) : Closeable {
    private val pending = AtomicReference<Closeable?>()
    fun start() { pending.getAndSet(power.handoff())?.close() }
    fun take() = pending.getAndSet(null)
    override fun close() { take()?.close() }
}

internal fun crossedForecastSlot(start: ZonedDateTime, end: ZonedDateTime): Boolean =
    start.zone != end.zone || start.toLocalDate() != end.toLocalDate() || stageAt(start) != stageAt(end)
