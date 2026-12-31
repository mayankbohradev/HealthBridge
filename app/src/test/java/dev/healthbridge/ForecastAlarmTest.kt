package dev.healthbridge

import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import java.time.*
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class ForecastAlarmTest {
    @Test fun androidCanRestoreTheAlarmWithoutOpeningTheApp() {
        val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        fun elements(key:String) = manifest.getElementsByTagName(key).let { nodes ->
            (0 until nodes.length).map { nodes.item(it) as Element }
        }
        val permissions = elements("uses-permission").map { it.getAttribute("android:name") }
        assertTrue("No user-granted exact alarm access", "android.permission.SCHEDULE_EXACT_ALARM" in permissions)
        assertTrue("android.permission.RECEIVE_BOOT_COMPLETED" in permissions)
        assertFalse("android.permission.USE_EXACT_ALARM" in permissions)
        val receiver = elements("receiver").single { it.getAttribute("android:name")==".ForecastAlarmReceiver" }
        assertEquals("false",receiver.getAttribute("android:exported"))
        val actions=receiver.getElementsByTagName("action").let { nodes ->
            (0 until nodes.length).map { (nodes.item(it) as Element).getAttribute("android:name") }
        }
        for (name in listOf("BOOT_COMPLETED","TIME_SET","TIMEZONE_CHANGED","MY_PACKAGE_REPLACED"))
            assertTrue(name,"android.intent.action.$name" in actions)
        assertTrue("android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" in actions)
    }

    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(hour:Int,minute:Int) = LocalDate.of(2025,1,5).atTime(hour,minute).atZone(zone)

    @Test fun eachUpcomingForecastHasItsOwnWakeTime() {
        for (hour in listOf(8,14,18,21,22,23)) {
            val now=at(hour-1,59)
            val scheduled=forecastSchedule(now).values
            assertTrue("Missing wake alarm at $hour:00",at(hour,0) in scheduled)
        }
    }

    private fun nextMorning(now: ZonedDateTime,catchUp: Boolean) =
        forecastSchedule(now,catchUp).getValue(ForecastTrigger("morning"))

    @Test fun alarmsAndTestsHaveTwelveDistinctActions() {
        assertEquals(12,forecastTriggers.size)
        assertEquals("dev.healthbridge.MORNING",ForecastTrigger("morning").action)
        for (trigger in dailyTriggers + testTriggers) {
            assertEquals(trigger,forecastTriggers[trigger.action])
        }
    }
    @Test fun legacyDiagnosticsUseOneAlarmAndStillExerciseAllSixStagesExactlyOnce() {
        for (sdk in listOf(29,30,31,37)) {
            val groups = diagnosticGroups(sdk)
            assertEquals(if (sdk < 31) 1 else 6,groups.size)
            assertEquals(forecastHours.keys.toList(),groups.values.flatten())
            assertTrue(groups.keys.all { it.diagnostic && forecastTriggers[it.action] == it })
            assertEquals(6,forecastSchedule(at(7,0)).size)
        }
    }
    @Test fun successMessageSeparatesAlarmDeliveriesFromForecastChecks() {
        for (sdk in listOf(29,30,31,37)) {
            val delivery = if (sdk < 31) "1 alarm" else "6 alarms"
            assertEquals("While locked, the phone received $delivery and completed 6 forecast checks.",
                lockedTestSummary(sdk,6))
        }
    }
    @Test fun eachDeliveryAdvancesOnlyTheSlotsAlreadyDue() {
        val hours = listOf(8,14,18,21,22,23)
        for (hour in hours) {
            val schedule = forecastSchedule(at(hour,0))
            assertEquals(hours.map { at(it,0).plusDays(if (it <= hour) 1 else 0) },schedule.values.toList())
            for ((trigger,due) in schedule) assertEquals(trigger.stage,stageAt(due))
        }
    }
    @Test fun restoreNeverBackfillsMissedSlotsOrOverridesFutureOnes() {
        for (hour in listOf(8,14,18,21,22,23)) {
            val now = at(hour,12)
            val due = forecastSchedule(now,true)
            val normal = forecastSchedule(now)
            val changed = due.filter { (trigger,time) -> time != normal[trigger] }
            assertEquals(mapOf(ForecastTrigger(stageAt(now)!!) to now.plusSeconds(5)),changed)
        }
    }
    @Test fun catchUpCannotCrossAnotherForecastOrMidnight() {
        for (hour in listOf(8,14,18,21,22,23,0)) {
            val now = at(hour,0).minusSeconds(4)
            assertEquals(forecastSchedule(now),forecastSchedule(now,true))
        }
    }

    @Test fun alarmAlwaysTargetsEightRatherThanTimeSinceStart() {
        assertEquals(at(8,0),nextMorning(at(7,59),false))
        assertEquals(at(8,0).plusDays(1),nextMorning(at(8,0),false))
        assertEquals(at(8,0).plusDays(1),nextMorning(at(15,53),false))
        assertEquals("morning",stageAt(at(8,0)))
        assertNull(stageAt(at(7,59)))
    }
    @Test fun restoreOnlyCatchesUpTheCurrentMorning() {
        assertEquals(at(8,0),nextMorning(at(7,50),true))
        assertEquals(at(8,7).plusSeconds(5),nextMorning(at(8,7),true))
        assertEquals(at(8,0).plusDays(1),nextMorning(at(14,0),true))
    }
    @Test fun diagnosticTimeBudgetDoesNotIncludeQueueTime() = runBlocking {
        val queue = Mutex(locked = true)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            queue.runForecastCheck(40L,{ true }) { true }
        }
        delay(80L)
        queue.unlock()
        assertEquals(ForecastCheck(true,true),waiting.await())
        assertFalse(queue.runForecastCheck(40L,{ true }) { delay(120L); true }.passed)
    }

    @Test fun replacingABatchSkipsItsQueuedHealthReads() = runBlocking {
        val queue = Mutex(locked = true)
        var current = true
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            queue.runForecastCheck(isLocked = { true },isCurrent = { current }) {
                error("Obsolete test attempted a health read")
            }
        }
        current = false
        queue.unlock()
        assertFalse(waiting.await().passed)
    }

    @Test fun unlockingWhileQueuedOrComputingNeverCountsAsLocked() = runBlocking {
        val queue = Mutex(locked = true)
        var locked = true
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            queue.runForecastCheck(isLocked = { locked }) { locked = true; true }
        }
        locked = false
        queue.unlock()
        assertEquals(ForecastCheck(true,false),waiting.await())
        val result = queue.runForecastCheck(isLocked = { locked }) { locked = false; true }
        assertEquals(ForecastCheck(true,false),result)
    }

    @Test fun missingLocalHourDoesNotWakeTheWrongStage() {
        val local = ZoneId.of("America/Nuuk")
        val now = LocalDate.of(2027,3,27).atTime(22,0).atZone(local)
        val trigger = ForecastTrigger("late_update")
        val next = now.toLocalDate().plusDays(1).atTime(23,0).atZone(local)
        for (check in listOf(now,now.minusDays(1).plusHours(1))) {
            assertEquals(next,forecastSchedule(check).getValue(trigger))
        }
    }

    @Test fun calendarAlarmSurvivesBothClockChanges() {
        val local=ZoneId.of("America/New_York")
        for ((d,hours) in listOf("2025-03-08" to 23L,"2025-11-01" to 25L)) {
            for ((stage,hour) in forecastHours) {
                val now=LocalDate.parse(d).atTime(hour,0).atZone(local)
                val next=forecastSchedule(now).getValue(ForecastTrigger(stage))
                assertEquals(LocalTime.of(hour,0),next.toLocalTime())
                assertEquals(hours,Duration.between(now,next).toHours())
            }
        }
    }
    @Test fun systemStopIsRespectedUntilAnotherExplicitStart() {
        assertFalse(userStoppedSinceStart(1200L,null))
        assertTrue(userStoppedSinceStart(1200L,1200L))
        assertTrue(userStoppedSinceStart(1200L,1300L))
        assertFalse(userStoppedSinceStart(1400L,1300L))
    }
    @Test fun serverAndForecastSwitchesBothControlTheAlarm() {
        assertTrue(shouldArmForecasts(true,true))
        assertFalse(shouldArmForecasts(false,true))
        assertFalse(shouldArmForecasts(true,false))
        assertFalse(shouldArmForecasts(false,false))
    }
}
