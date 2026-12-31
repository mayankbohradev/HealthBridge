package dev.healthbridge

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class RemoteTest {
    private val key = "hb2_" + "a".repeat(43)
    private val user = Agent("Claude", key, false)
    private val grant = fingerprint(key)
    private fun message(name: String, args: JsonObject = buildJsonObject {}, agent: String = grant) =
        buildJsonObject {
            put("op","call")
            put("agent",agent)
            put("name",name)
            put("arguments",args)
        }
    @Test fun restoringMealAccessCannotReviveAnOldWrite() {
        val initial = user.changeWrite(true)
        val revoked = initial.changeWrite(false)
        val restored = revoked.changeWrite(true)
        assertTrue(initial.stillPermitted(initial, true))
        assertFalse(initial.stillPermitted(revoked, true))
        assertFalse(initial.stillPermitted(restored, true))
        assertFalse(initial.stillPermitted(null, true))
        assertTrue(restored.stillPermitted(restored, true))
        assertTrue(initial.stillPermitted(restored, false))
        assertFalse(initial.stillPermitted(restored.copy(key = "rotated"), false))
    }

    @Test fun secureOriginsOnly() {
        assertEquals("https://one.workers.dev", validateGateway("https://one.workers.dev/"))
        for (url in listOf("http://host","https://one.com/x","https://x@one.com","https://one.com?api_key=123","https://localhost:8888")) {
            assertNull(validateGateway(url))
        }
    }
    @Test fun phoneEnforcesPermissionsEvenForPreviouslyAuthorizedAgents() = runBlocking {
        var active = listOf(user)
        val calls = mutableListOf<Command>()
        val remote = PhoneRouter({active}, LinkCodes(), { _, command ->
            calls += command
            buildJsonObject { put("result", true) }
        })
        val list = buildJsonObject { put("op","list"); put("agent",grant) }
        assertEquals(64, remote.route(list).getValue("tools").jsonArray.size)
        assertEquals(401,remote.route(message("get_daily_summary",agent="other")).getValue("status").jsonPrimitive.int)
        assertEquals(403,remote.route(message("log_nutrition")).getValue("status").jsonPrimitive.int)
        assertEquals(403,remote.route(message("delete_nutrition_log")).getValue("status").jsonPrimitive.int)
        for(tool in listOf("log_workout_rpe","log_caffeine_event","log_daily_check_in","save_beverage_profile","log_caffeine_free_day"))
            assertEquals(403,remote.route(message(tool)).getValue("status").jsonPrimitive.int)
        assertTrue(calls.isEmpty())
        remote.route(message("get_daily_summary"))
        assertEquals(1,calls.size)
        remote.route(message("get_meal"))
        assertEquals("get_meal",(calls.last() as Command.Window).tool)
        active = listOf(user.copy(write=true))
        assertEquals(71, remote.route(list).getValue("tools").jsonArray.size)
        assertEquals(403,remote.route(message("shell")).getValue("status").jsonPrimitive.int)
        active = emptyList()
        assertEquals(401,remote.route(list).getValue("status").jsonPrimitive.int)
    }
    @Test fun chatGptAdvertisesWholeServingNutrientsWithoutChangingOtherClients() = runBlocking {
        var agent = user.copy(name = "ChatGPT", write = true)
        val router = PhoneRouter({ listOf(agent) }, LinkCodes()) { _, _ -> error("list must not execute") }
        suspend fun tools(): Map<String, JsonObject> {
            val request = buildJsonObject { put("op", "list"); put("agent", grant) }
            return router.route(request).getValue("tools").jsonArray.associate {
                it.jsonObject.getValue("name").jsonPrimitive.content to it.jsonObject
            }
        }
        val chat = tools()
        val meal = chat.getValue("log_nutrition")
        val schema = meal.getValue("inputSchema").jsonObject
        val required = schema.getValue("required").jsonArray.map { it.jsonPrimitive.content }.toSet()
        val nutrients = setOf("fiber_g", "sodium_mg")
        assertEquals(setOf("meal_type", "food_name", "calories", "protein_g", "carbs_g", "fat_g") + nutrients, required)
        for (name in listOf("log_nutrition", "get_meal_preview")) {
            val tool = chat.getValue(name)
            val description = tool.getValue("description").jsonPrimitive.content
            assertTrue(description.contains("estimate", ignoreCase = true))
            assertTrue(nutrients.all { it in description })
            assertTrue("confirm" in description.lowercase())
            if (name == "log_nutrition") {
                assertTrue("get_meal_diary" in description)
                assertTrue("already approved" in description)
                // Leave room for the gateway's 121-character receipt and sync warning.
                assertTrue(description.length <= 379)
            } else {
                assertTrue("optional" in description.lowercase())
                assertTrue("unknown" in description.lowercase())
            }
            val input = tool.getValue("inputSchema").jsonObject
            val properties = input.getValue("properties").jsonObject
            for (key in nutrients) assertFalse(properties.getValue(key).toString().contains("Omit"))
        }
        agent = agent.copy(name = "Claude")
        val others = tools()
        assertEquals(chat.keys, others.keys)
        for ((name, tool) in others) {
            if (name !in setOf("log_nutrition", "get_meal_preview")) assertEquals(tool, chat[name])
            else assertEquals(Json.encodeToJsonElement(definitions.getValue(name).schema), tool["inputSchema"])
        }
        agent = agent.copy(name = "ChatGPT", write = false)
        assertFalse("log_nutrition" in tools())
    }

    @Test fun chatGptRejectsMissingNutrientsBeforeAnyWriteAndPreservesActualZero() = runBlocking {
        var agent = user.copy(name = "ChatGPT", write = true)
        val calls = mutableListOf<Command>()
        val router = PhoneRouter({ listOf(agent) }, LinkCodes()) { _, command ->
            calls += command
            buildJsonObject { put("ok", true) }
        }
        val base = buildJsonObject {
            put("food_name", "Example serving"); put("meal_type", "snack")
            put("calories", 90); put("carbs_g", 18); put("protein_g", 2); put("fat_g", 1)
        }
        val full = JsonObject(base + mapOf("fiber_g" to JsonPrimitive(0), "sodium_mg" to JsonPrimitive(125.5)))
        for (input in listOf(base, JsonObject(full - "fiber_g"), JsonObject(full - "sodium_mg"),
                JsonObject(full + ("fiber_g" to JsonNull)), JsonObject(full + ("sodium_mg" to JsonPrimitive(-1))))) {
            val result = router.route(message("log_nutrition", input))
            assertTrue(result.getValue("isError").jsonPrimitive.boolean)
            assertTrue(calls.isEmpty())
        }
        router.route(message("log_nutrition", full))
        val saved = calls.single() as Command.Log
        assertEquals(0.0, saved.fiberGrams!!, 0.0)
        assertEquals(125.5, saved.sodiumMg!!, 0.0)
        router.route(message("get_meal_preview", base))
        assertTrue(calls.last() is Command.Preview)
        agent = agent.copy(name = "Claude")
        router.route(message("log_nutrition", base))
        assertEquals(3, calls.size)
        assertNull((calls.last() as Command.Log).sodiumMg)
    }

    @Test fun linkCodesAreOneUseAndExpire() {
        var clock = 10L
        val codes = LinkCodes { clock }
        val first = codes.issue(user)
        assertNull(codes.consume("wrong"))
        assertEquals(grant,codes.consume(fingerprint(first)))
        assertNull(codes.consume(fingerprint(first)))
        val second = codes.issue(user)
        clock += 301_000L
        assertNull(codes.consume(fingerprint(second)))
    }
    @Test fun remoteCancellationLeavesLocalAndOtherApprovalsAlone() = runBlocking {
        val gate = DeleteGate { 0L }
        val local = async(start=CoroutineStart.UNDISPATCHED) { gate.confirm(null,"id-a") }
        gate.cancelRemote()
        gate.answer(gate.pending.value!!, true)
        assertTrue(local.await())
        val remote = async(start=CoroutineStart.UNDISPATCHED) { gate.confirm("Claude","id-b") }
        gate.cancelRemote("Grok Bot")
        assertFalse(gate.pending.value!!.decision.isCompleted)
        gate.cancelRemote("Claude")
        assertFalse(remote.await())
        assertNull(gate.pending.value)
    }

    @Test fun revocationBeforeApprovalRegistrationReleasesTheSlot() = runBlocking {
        val gate = DeleteGate { 0L }
        try {
            gate.confirm("Claude","revoked") {
                assertNotNull(gate.pending.value)
                throw BridgeFailure("REVOKED", "Access removed")
            }
            fail("Expected revocation")
        } catch (_: BridgeFailure) {
            assertNull(gate.pending.value)
        }
        val next = async(start=CoroutineStart.UNDISPATCHED) { gate.confirm(null,"local") }
        gate.answer(gate.pending.value!!, true)
        assertTrue(next.await())
    }

    @Test fun pendingApprovalCannotBlockAnotherRequestAfterSuspend() = runBlocking {
        var now = 20L
        val gate = DeleteGate { now }
        val first = async(start=CoroutineStart.UNDISPATCHED) { gate.confirm(null,"old") }
        val obsolete = gate.pending.value!!
        now += 32_000L
        val second = async(start=CoroutineStart.UNDISPATCHED) { gate.confirm(null,"new") }
        val current = gate.pending.value!!
        assertEquals("new",current.recordId)
        gate.answer(obsolete,true)
        assertFalse(first.await())
        assertFalse(second.isCompleted)
        gate.answer(current,true)
        assertTrue(second.await())
    }

    @Test fun suspendedTimeCountsTowardsApprovalLifetime() = runBlocking {
        var now = 0L
        val gate = DeleteGate { now }
        val request = async(start=CoroutineStart.UNDISPATCHED) { gate.confirm(null,"meal") }
        now += 32_000L
        gate.answer(gate.pending.value!!,true)
        assertFalse(request.await())
        assertNull(gate.pending.value)
        val valid = async(start=CoroutineStart.UNDISPATCHED) { gate.confirm("client","check-in") }
        now += 31_999L
        gate.answer(gate.pending.value!!,true)
        assertTrue(valid.await())
    }

    @Test fun deletionNeedsFreshApproval() = runBlocking {
        val gate = DeleteGate { 0L }
        val first = async(start=CoroutineStart.UNDISPATCHED) { gate.confirm("Claude","id-a") }
        val question = gate.pending.value!!
        assertFalse(gate.confirm("Grok","id-b"))
        gate.answer(question, false)
        assertFalse(first.await())
        val next = async(start=CoroutineStart.UNDISPATCHED) { gate.confirm("Grok","id-b") }
        gate.answer(question,true)
        assertFalse(next.isCompleted)
        gate.answer(gate.pending.value!!, true)
        assertTrue(next.await())
        assertNull(gate.pending.value)
    }
}
