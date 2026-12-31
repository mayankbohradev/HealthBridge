package dev.healthbridge

import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.json.*

class StateTest {
    @Test fun requestLogRetainsOnlyTenNewest() {
        val log = RequestLog()
        repeat(12) { log.record("tool-$it", "OK") }
        assertEquals((11 downTo 2).map { "tool-$it" }, log.entries.value.map { it.name })
    }

    @Test fun acceptsOnlyThePublishedDestinations() {
        assertTrue(allowedDestination("127.0.0.1", null))
        assertTrue(allowedDestination("192.0.2.40", "192.0.2.40"))
        assertFalse(allowedDestination("192.0.2.41", null))
        assertFalse(allowedDestination("192.0.2.41", "192.0.2.40"))
    }

    @Test fun deniedAndPartialCallsAreDistinct() {
        val denied = failure("PERMISSION", "Grant access.")
        val absent = buildJsonObject { put("date","2026-03-08"); put("sleep",denied); put("nutrition",denied) }
        assertTrue(toolFailed(absent))
        assertTrue(toolFailed(denied))
        assertFalse(toolFailed(buildJsonObject { put("sleep", denied); put("nutrition", buildJsonObject {}) }))
        assertFalse(toolFailed(buildJsonObject { put("recordId","one"); put("totalsError",denied) }))
    }

    @Test fun optionalNutritionDoesNotBlockToolReadiness() {
        assertEquals("Tools ready", readStatus(9, 9, false))
        assertEquals("Granted", readStatus(9, 9, true))
        assertEquals("Not granted", readStatus(0, 9, false))
        assertEquals("8 of 9", readStatus(8, 9, true))
    }

    @Test fun idleStatusExplainsNetworkRisk() {
        assertTrue(batteryMessage(false).contains("Wi-Fi may pause"))
        assertTrue(batteryMessage(true).contains("off"))
    }

    @Test fun tokenIsUrlSafeAndFresh() {
        val one = newToken()
        assertTrue(one.matches(Regex("[A-Za-z0-9_-]{43}")))
        assertNotEquals(one, newToken())
    }
}
