package dev.healthbridge

import java.time.*
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class BridgeTest {
    private val now = ZonedDateTime.parse("2026-03-09T08:30:15-04:00[America/New_York]")

    @Test fun localDatesAndDaylightSaving() {
        assertEquals(12, mealTime("2026-03-08", now).hour)
        assertEquals(now, mealTime(null, now))
        assertEquals(now, mealTime("2026-03-09", now))
        val window = dayWindow(LocalDate.parse("2026-03-08"), now.zone)
        assertEquals(23L, Duration.between(window.first, window.second).toHours())
        for (date in listOf("2026-02-29","2026-03-10", "03/08/26", "")) {
            assertThrows(IllegalArgumentException::class.java) { mealTime(date, now) }
        }
    }

    @Test fun writeIsAcknowledgedEvenWhenRefreshFails() = runBlocking {
        val response = afterInsert("saved-id") { throw SecurityException() }
        assertEquals("saved-id", response["recordId"]?.jsonPrimitive?.content)
        assertTrue("totalsError" in response)
        assertThrows(CancellationException::class.java) {
            runBlocking { afterInsert("x") { throw CancellationException() } }
        }
        Unit
    }

    @Test fun nutritionUsesKcalAndGrams() {
        val rice = nutritionRecord(now, "lunch", "Rice", 245.0, 2.5, 50.0, 0.0)
        val nuts = nutritionRecord(now, "snack", "Nuts", 100.5, 5.0, 7.0, 8.5)
        assertEquals(now.toInstant(), rice.startTime)
        assertTrue(rice.endTime > rice.startTime)
        assertEquals("Rice", rice.name)
        assertEquals(2, rice.mealType)
        assertEquals(4, nuts.mealType)
        assertEquals(Json.parseToJsonElement("""{"calories":345.5,"protein_g":7.5,"carbs_g":57.0,"fat_g":8.5}"""),
            totals(listOf(rice, nuts)))
    }

    @Test fun argumentsAndDefaults() {
        val log = """{"food_name":"Rice","meal_type":"lunch","calories":200,"protein_g":3.5,"carbs_g":45,"fat_g":0,"date":null}"""
        fun check(text: String) = parseCall("log_nutrition", Json.parseToJsonElement(text).jsonObject, now)
        val meal = check(log) as Command.Log
        assertEquals("Rice", meal.name)
        assertEquals(0.0, meal.fat, 0.0)
        for (bad in listOf(log.replace("Rice"," "), log.replace("200","-1"), log.replace("200","false"),
            log.replace("200","\"200\""), log.replace("lunch","brunch"), log.replace("protein_g","wrong"))) {
            assertThrows(IllegalArgumentException::class.java) { check(bad) }
        }
        for ((name, count) in mapOf("get_sleep_analysis" to 7,"get_workouts" to 14,
            "get_body_composition" to 5,"get_vitals_snapshot" to 24)) {
            assertEquals(count, (parseCall(name, buildJsonObject {}, now) as Command.Query).count)
        }
        assertEquals(now.toLocalDate(), (parseCall("get_daily_summary", buildJsonObject {}, now) as Command.Summary).date)
        for (n in listOf("0", "31", "false", "null", "0.5")) {
            assertThrows(IllegalArgumentException::class.java) {
                parseCall("get_sleep_analysis", Json.parseToJsonElement("""{"days":$n}""").jsonObject, now)
            }
        }
    }

    @Test fun liveServerRequiresBearerListsToolsAndHonorsRotation() {
        var token = "first"
        val calls = mutableListOf<Command>()
        val server = McpServerManager({token}, { command ->
            calls.add(command)
            buildJsonObject { put("ok",true) }
        }, { _, _ -> })
        val port = server.start("127.0.0.1", 0, null)
        var session: String? = null
        fun rpc(json: String, auth: String? = "Bearer first", origin: String? = null, code: Int = 200): JsonObject {
            val http = URL("http://127.0.0.1:$port/mcp").openConnection() as HttpURLConnection
            http.connectTimeout = 5000
            http.readTimeout = 5000
            http.setRequestProperty("Content-Type", "application/json")
            http.setRequestProperty("Accept", "application/json, text/event-stream")
            auth?.let { http.setRequestProperty("Authorization", it) }
            origin?.let { http.setRequestProperty("Origin", it); assertEquals(it, http.getRequestProperty("Origin")) }
            session?.let {
                http.setRequestProperty("Mcp-Session-Id", it)
                http.setRequestProperty("MCP-Protocol-Version", "2025-11-25")
            }
            http.doOutput = true
            http.outputStream.use { it.write(json.toByteArray()) }
            val body = (if (http.responseCode >= 400) http.errorStream else http.inputStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            assertEquals(body, code, http.responseCode)
            http.getHeaderField("Mcp-Session-Id")?.let { session = it }
            http.disconnect()
            return if (code == 200) Json.parseToJsonElement(body).jsonObject.getValue("result").jsonObject else buildJsonObject {}
        }
        try {
            val init = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"fixture","version":"1"}}}"""
            rpc(init, null, code=401)
            rpc(init, "Bearer invalid", code=401)
            rpc(init, origin="https://foreign.invalid", code=403)
            rpc(init)
            assertNotNull(session)
            rpc("""{"jsonrpc":"2.0","method":"notifications/initialized"}""",code=202)
            fun stream(auth: String): HttpURLConnection {
                val connection = URL("http://127.0.0.1:$port/mcp").openConnection() as HttpURLConnection
                connection.connectTimeout = 4000
                connection.readTimeout = 4000
                connection.setRequestProperty("Authorization", auth)
                connection.setRequestProperty("Mcp-Session-Id", session)
                connection.setRequestProperty("MCP-Protocol-Version", "2025-11-25")
                connection.setRequestProperty("Accept", "text/event-stream")
                return connection
            }
            stream("Bearer invalid").apply {
                assertEquals(401, responseCode)
                disconnect()
            }
            stream("Bearer first").apply {
                assertEquals(200, responseCode)
                assertTrue(contentType.startsWith("text/event-stream"))
                disconnect()
            }
            val listing = rpc("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")
            val tools = listing.getValue("tools").jsonArray.map { it.jsonObject }
            assertEquals(definitions.keys, tools.map { it.getValue("name").jsonPrimitive.content }.toSet())
            val invoke = """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"get_sleep_analysis","arguments":{"days":7}}}"""
            assertEquals(JsonPrimitive(true), rpc(invoke)["structuredContent"]?.jsonObject?.get("ok"))
            assertEquals(JsonPrimitive(true), rpc(invoke.replace(":7",":31"))["isError"])
            token = "second"
            rpc(invoke,code=401)
            rpc(invoke,"Bearer second")
            assertEquals(2,calls.size)
            val insert = """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"log_nutrition","arguments":{"meal_type":"snack","food_name":"Nuts","calories":100,"protein_g":3.5,"carbs_g":4,"fat_g":8}}}"""
            rpc(insert, "Bearer second")
            assertEquals(Command.Log("snack", "Nuts", 100.0, 3.5, 4.0, 8.0, null), calls.last())
            val delete = """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"delete_nutrition_log","arguments":{"record_id":"meal-1"}}}"""
            rpc(delete, "Bearer second")
            assertEquals(Command.Delete("meal-1"), calls.last())
            server.stop()
            assertEquals(port, server.start("127.0.0.1", port, null))
            session = null
            rpc(init, "Bearer second")
            assertNotNull(session)
        } finally {
            server.stop()
        }
    }
}
