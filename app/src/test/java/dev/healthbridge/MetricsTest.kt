package dev.healthbridge

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class MetricsTest {
    @Test fun sampleStatisticsIncludePeaksAndIgnoreMissingData() {
        val values = Samples("bpm")
        assertEquals(JsonNull, values.json()["average"])
        values.add(65f, 62f, 77f)
        values.add(null, null, null)
        values.add(75f, 70f, 99f)
        val result = values.json()
        assertEquals(70.0, result.getValue("average").jsonPrimitive.double, 0.0)
        assertEquals(62.0, result.getValue("min").jsonPrimitive.double, 0.0)
        assertEquals(99.0, result.getValue("max").jsonPrimitive.double, 0.0)
        assertEquals(2, result.getValue("samples").jsonPrimitive.int)
    }

    @Test fun repeatedStagesAreAddedBeforeRounding() {
        val result = stageMinutes(listOf("LIGHT" to 90L, "LIGHT" to 30L, "DEEP" to 180L, "AWAKE" to 60L))
        assertEquals(2L, result["light"])
        assertEquals(3L, result["deep"])
        assertEquals(1L, result["awake"])
        assertEquals(0L, result["rem"])
        assertTrue(stageMinutes(emptyList()).isEmpty())
    }
}
