package dev.healthbridge

import java.io.File
import java.time.ZonedDateTime
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class BackgroundPowerTest {
    @Test fun idleServerDoesNotReserveHardware() {
        val source = File("src/main/java/dev/healthbridge/McpForegroundService.kt").readText()
        assertFalse("An idle listener must not pin the CPU",source.contains(".newWakeLock("))
        assertFalse("An idle listener must not force Wi-Fi performance mode",source.contains(".createWifiLock("))
    }

    @Test fun noWakeLockBetweenJobsAndReleaseOnEveryExit() = runBlocking {
        var held = 0
        var acquisitions = 0
        val power = WorkPower { job ->
            assertTrue(job.timeoutMillis in 1L..65_000L)
            held++
            acquisitions++
            java.io.Closeable { held-- }
        }
        assertEquals(0,acquisitions)
        val answer = power.during(ActiveWork.Forecast) { assertEquals(1,held); 42 }
        assertEquals(42,answer)
        assertEquals(0,held)
        assertThrows(IllegalStateException::class.java) {
            runBlocking { power.during(ActiveWork.Learning) { error("provider failed") } }
        }
        assertEquals(0,held)
        val request = launch(start = CoroutineStart.UNDISPATCHED) {
            power.during(ActiveWork.Request) { awaitCancellation() }
        }
        assertEquals(1,held)
        power.during(ActiveWork.Forecast) { assertEquals(2,held) }
        assertEquals(1,held)
        request.cancelAndJoin()
        assertEquals(0,held)
        assertEquals(4,acquisitions)
    }

    @Test fun healthySchedulerWaitsForTheNextForecast() {
        val overnight = 9 * 3_600_000L
        assertEquals(overnight,forecastDelayMillis(overnight,true,false,true))
        assertEquals(300_000L,forecastDelayMillis(overnight,true,true,true))
        assertEquals(900_000L,forecastDelayMillis(overnight,true,false,false))
        assertEquals(900_000L,forecastDelayMillis(overnight,false,false,true))
        assertEquals(5_000L,forecastDelayMillis(5_000L,false,true,false))
        assertEquals(1_000L,forecastDelayMillis(-500L,true,false,true))
    }

    @Test fun offlineTunnelWaitsUntilConnectivityReturnsAndCancelsCleanly() = runBlocking {
        val registered = CompletableDeferred<Unit>()
        val ready = CompletableDeferred<Unit>()
        var callbacks = 0
        lateinit var notifyNetwork: () -> Unit
        val job = launch {
            waitForRoute { notify ->
                callbacks++
                notifyNetwork = notify
                registered.complete(Unit)
                java.io.Closeable { callbacks-- }
            }
            ready.complete(Unit)
        }
        registered.await()
        assertFalse(ready.isCompleted)
        notifyNetwork()
        job.join()
        assertTrue(ready.isCompleted)
        assertEquals(0,callbacks)

        val waiting = CompletableDeferred<Unit>()
        val stopped = launch {
            waitForRoute {
                callbacks++
                waiting.complete(Unit)
                java.io.Closeable { callbacks-- }
            }
        }
        waiting.await()
        stopped.cancelAndJoin()
        assertEquals(0,callbacks)
    }

    @Test fun routeAppearingDuringRegistrationIsNotMissed() = runBlocking {
        var released = false
        waitForRoute { connected ->
            connected()
            connected()
            java.io.Closeable { released = true }
        }
        assertTrue(released)
    }

    @Test fun healthyForecastsNeedNoExtraAlarmsWithAccess() {
        val now = ZonedDateTime.parse("2027-01-02T09:00:00+05:30")
        val due = now.withHour(14)
        val plan = ForecastFallback()
        assertNull(plan.next(now,due,exact = true,retry = false))
        assertEquals(due,plan.next(now,due,exact = false,retry = false))
        assertEquals(due,plan.next(due.minusMinutes(5),due,exact = false,retry = true))
    }
    @Test fun lateFailureCannotWakeThePhoneAfterMidnight() {
        val now = ZonedDateTime.parse("2027-01-02T23:55:00+05:30")
        val due = now.plusDays(1).withHour(8).withMinute(0)
        val plan = ForecastFallback()
        assertNull(plan.next(now,due,true,true))
        assertEquals(due,plan.next(now,due,false,true))
    }

    @Test fun retryWakeIsBoundedAndCannotDisplaceTheNextForecast() {
        val now = ZonedDateTime.parse("2027-01-02T14:00:00+05:30")
        val due = now.withHour(18)
        val plan = ForecastFallback()
        assertEquals(now.plusMinutes(10),plan.next(now,due,true,true))
        assertEquals(now.plusMinutes(10),plan.next(now.plusMinutes(5),due,true,true))
        assertNull(plan.next(now.plusMinutes(10),due,true,true))
        assertNull(plan.next(now.plusMinutes(15),due,true,true))
        assertEquals(due,plan.next(now.plusMinutes(15),due,false,true))
        assertEquals(due.plusMinutes(10),plan.next(due,due.withHour(21),true,true))
        assertNull(plan.next(due.plusMinutes(1),due.withHour(21),true,false))
    }

    @Test fun handoffKeepsOnePendingLockAndReleasesAfterWorkOrStop() {
        var held = 0
        val lock = ForecastWake(WorkPower {
            assertEquals(ActiveWork.Handoff,it)
            assertEquals(10_000L,it.timeoutMillis)
            held++
            java.io.Closeable { held-- }
        })
        lock.start()
        lock.start()
        assertEquals(1,held)
        lock.take().use {
            assertEquals(1,held)
            lock.start()
            assertEquals(2,held)
        }
        assertEquals(1,held)
        lock.close()
        assertEquals(0,held)
    }

    @Test fun slowReadsMustNotSkipNextStageOrMisapplyTheOldClock() {
        val before = ZonedDateTime.parse("2027-01-02T17:59:50+05:30")
        assertFalse(crossedForecastSlot(before,before.plusSeconds(5)))
        assertTrue(crossedForecastSlot(before,before.plusSeconds(10)))
        assertTrue(crossedForecastSlot(before,before.plusDays(1)))
        assertTrue(crossedForecastSlot(before,before.withZoneSameLocal(java.time.ZoneOffset.UTC)))
    }
}
