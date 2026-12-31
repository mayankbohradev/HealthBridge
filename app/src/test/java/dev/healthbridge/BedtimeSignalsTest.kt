package dev.healthbridge

import android.app.usage.UsageEvents.Event
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class BedtimeSignalsTest {
    private val now = 1_730_000_000_000L
    private fun minutesAgo(minutes: Int) = now - minutes * 60_000L

    @Test fun countsBothEdgesAndOnlyObservedUserInteractions() {
        val window = PhoneUseWindow(now)
        window.accept(Event.SCREEN_NON_INTERACTIVE, minutesAgo(100))
        window.accept(Event.SCREEN_INTERACTIVE, minutesAgo(43))
        window.accept(Event.USER_INTERACTION, minutesAgo(42))
        window.accept(Event.SCREEN_NON_INTERACTIVE, minutesAgo(13))
        window.accept(Event.SCREEN_INTERACTIVE, minutesAgo(7))
        window.accept(Event.USER_INTERACTION, minutesAgo(4))
        window.accept(Event.ACTIVITY_RESUMED, minutesAgo(1))
        window.accept(Event.USER_INTERACTION, now + 1)
        assertEquals(buildJsonObject {
            put("screenOnMinutesLast2h", 57)
            put("lastInteractionMinutesAgo", 4)
        }, window.summary(true))
    }

    @Test fun missingHistoryOrRestartCannotMasqueradeAsLowUsage() {
        val window = PhoneUseWindow(now)
        window.accept(Event.USER_INTERACTION, minutesAgo(121))
        assertTrue(window.summary(false).isEmpty())
        window.accept(Event.SCREEN_INTERACTIVE, minutesAgo(80))
        assertTrue(window.summary(false).isEmpty())
        window.accept(Event.DEVICE_SHUTDOWN, minutesAgo(50))
        window.accept(Event.DEVICE_STARTUP, minutesAgo(40))
        window.accept(Event.USER_INTERACTION, minutesAgo(2))
        assertEquals(buildJsonObject { put("lastInteractionMinutesAgo", 2) }, window.summary(true))
    }

    @Test fun boundaryEventsCountOnlyOnceAndFractionalMinutesAccumulate() {
        val window = PhoneUseWindow(now)
        window.accept(Event.SCREEN_INTERACTIVE, minutesAgo(120))
        window.accept(Event.SCREEN_INTERACTIVE, minutesAgo(120))
        window.accept(Event.SCREEN_NON_INTERACTIVE, minutesAgo(120) + 35_000)
        window.accept(Event.SCREEN_INTERACTIVE, now - 30_000)
        assertEquals(buildJsonObject { put("screenOnMinutesLast2h", 1) }, window.summary(true))
    }

    @Test fun acceptsOptionalPlanAndNormalizesClockTimes() {
        assertEquals(buildJsonObject {
            put("plannedBedtime", "23:45")
            put("plannedWake", "06:00")
            put("sleepiness", 5)
            put("bedtimeMode", false)
        }, validatedBedPlan("2345", "06:00", 5, false))
        assertTrue(validatedBedPlan("", "", null, null)!!.isEmpty())
        assertEquals(buildJsonObject { put("plannedBedtime", "00:00") },
            validatedBedPlan("00:00", "", null, null))
    }

    @Test fun rejectsInvalidTimesAndRatings() {
        for (bad in listOf("2400", "23:60", "00:00:00", "7", "1:230")) {
            assertNull(validatedBedPlan(bad, "", null, null))
        }
        assertNull(validatedBedPlan("06:30", "", null, null))
        assertNull(validatedBedPlan("", "14:00", null, null))
        assertNull(validatedBedPlan("04:30", "03:00", null, null))
        assertNull(validatedBedPlan("2330", "23:30", null, null))
        assertNull(validatedBedPlan("", "0900", 0, null))
        assertNull(validatedBedPlan("", "", 6, true))
    }
}
