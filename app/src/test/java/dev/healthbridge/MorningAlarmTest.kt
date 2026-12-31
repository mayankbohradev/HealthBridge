package dev.healthbridge

import java.io.File
import java.time.*
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class MorningAlarmTest {
    @Test fun androidCanRestoreTheAlarmWithoutOpeningTheApp() {
        val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        fun elements(key:String) = manifest.getElementsByTagName(key).let { nodes ->
            (0 until nodes.length).map { nodes.item(it) as Element }
        }
        val permissions = elements("uses-permission").map { it.getAttribute("android:name") }
        assertTrue("No user-granted exact alarm access", "android.permission.SCHEDULE_EXACT_ALARM" in permissions)
        assertTrue("android.permission.RECEIVE_BOOT_COMPLETED" in permissions)
        assertFalse("android.permission.USE_EXACT_ALARM" in permissions)
        val receiver = elements("receiver").single { it.getAttribute("android:name")==".MorningAlarmReceiver" }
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

    @Test fun alarmAlwaysTargetsEightRatherThanTimeSinceStart() {
        assertEquals(at(8,0),nextMorning(at(7,59),false))
        assertEquals(at(8,0).plusDays(1),nextMorning(at(8,0),false))
        assertEquals(at(8,0).plusDays(1),nextMorning(at(15,53),false))
        assertEquals("morning",stageAt(at(8,0)))
        assertNull(stageAt(at(7,59)))
    }
    @Test fun restoreOnlyCatchesUpTheCurrentMorning() {
        assertEquals(at(8,0),nextMorning(at(7,50),true))
        assertEquals(at(8,7).plusSeconds(3),nextMorning(at(8,7),true))
        assertEquals(at(8,0).plusDays(1),nextMorning(at(14,0),true))
    }
    @Test fun calendarAlarmSurvivesBothClockChanges() {
        val local=ZoneId.of("America/New_York")
        for ((d,hours) in listOf("2025-03-08" to 23L,"2025-11-01" to 25L)) {
            val now=LocalDate.parse(d).atTime(8,0).atZone(local)
            val next=nextMorning(now,false)
            assertEquals(LocalTime.of(8,0),next.toLocalTime())
            assertEquals(hours,Duration.between(now,next).toHours())
        }
    }
    @Test fun systemStopIsRespectedUntilAnotherExplicitStart() {
        assertFalse(userStoppedSinceStart(1200L,null))
        assertTrue(userStoppedSinceStart(1200L,1200L))
        assertTrue(userStoppedSinceStart(1200L,1300L))
        assertFalse(userStoppedSinceStart(1400L,1300L))
    }
    @Test fun serverAndForecastSwitchesBothControlTheAlarm() {
        assertTrue(shouldArmMorning(true,true))
        assertFalse(shouldArmMorning(false,true))
        assertFalse(shouldArmMorning(true,false))
        assertFalse(shouldArmMorning(false,false))
    }
}
