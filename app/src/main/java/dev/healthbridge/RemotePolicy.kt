package dev.healthbridge

import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import android.os.SystemClock
import java.net.URI
import java.security.MessageDigest
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*

internal val agentNames = listOf("Claude", "Grok Bot", "ChatGPT", "Muse", "Gemini", "Other")
internal data class Agent(val name: String, val key: String, val write: Boolean, val revision: Long = 0, val personal:Boolean = false, val samsungFood:Boolean = false) {
    val id = fingerprint(key)
    // In-flight requests hold the revision they started with, even after a permission is restored.
    fun changeWrite(allow: Boolean) = copy(write = allow, revision = revision + 1)
    fun changePersonal(allow:Boolean) = copy(personal=allow,revision=revision+1)
    fun changeFood(allow:Boolean) = copy(samsungFood=allow,revision=revision+1)
    fun stillPermitted(active: Agent?, needsWrite: Boolean) =
        active != null && id == active.id && (!needsWrite || (write && active.write && revision == active.revision))
}

internal fun personalAllowed(command:Command, agent:Agent?):Boolean =
    when ((command as? Command.Window)?.tool) {
        "get_samsung_nutrition" -> agent?.samsungFood==true
        in privateTools -> agent?.personal==true
        else -> true
    }

internal fun validateGateway(value: String): String? = runCatching {
    val u = URI(value)
    require(u.scheme == "https" && !u.host.isNullOrBlank() && u.host.contains('.'))
    require(u.port == -1 && u.userInfo == null && u.rawQuery == null && u.rawFragment == null)
    require(u.rawPath == "" || u.rawPath == "/")
    "https://${u.host}"
}.getOrNull()

internal fun fingerprint(secret: String): String =
    MessageDigest.getInstance("SHA-256").digest(secret.toByteArray()).joinToString("") { "%02x".format(it) }

// Only the digest of each temporary authorization code stays in memory.
internal class LinkCodes(private val clock: () -> Long = SystemClock::elapsedRealtime) {
    private data class Grant(val code: String, val id: String, val expires: Long)
    private var pending: Grant? = null
    @Synchronized fun issue(agent: Agent): String {
        val code = "link_" + newToken()
        pending = Grant(fingerprint(code), agent.id, clock() + 300_000)
        return code
    }
    @Synchronized fun consume(hash: String): String? {
        val grant = pending ?: return null
        if (grant.code != hash) return null
        pending = null
        return grant.id.takeIf { clock() < grant.expires }
    }
    @Synchronized fun clear() { pending = null }
}

internal class DeleteGate(private val clock: () -> Long = SystemClock::elapsedRealtime) {
    class Approval(val agent: String, val recordId: String, val remote: Boolean, val details:String?, val deadline: Long) {
        val decision = CompletableDeferred<Boolean>()
    }
    val pending = MutableStateFlow<Approval?>(null)

    fun expire() {
        val item = pending.value ?: return
        if (clock() >= item.deadline && pending.compareAndSet(item,null)) item.decision.complete(false)
    }

    suspend fun confirm(agent: String?, recordId: String, details:String?=null, authorize: () -> Unit = {}): Boolean {
        // Coroutine timers pause during device sleep. Approvals must still expire.
        expire()
        val deadline = clock() + 32_000L
        val question = Approval(agent ?: "Local client", recordId, agent != null, details, deadline)
        if (!pending.compareAndSet(null, question)) return false
        try {
            // If access changed before this approval took the slot, release it immediately.
            authorize()
            return withTimeoutOrNull(32_000) { question.decision.await() } == true && clock() < deadline
        } finally {
            pending.compareAndSet(question, null)
        }
    }
    fun answer(question: Approval, approved: Boolean) {
        expire()
        if (pending.value === question) question.decision.complete(approved)
    }
    fun cancelRemote(agent: String? = null) {
        val question = pending.value ?: return
        if (question.remote && (agent == null || agent == question.agent)) question.decision.complete(false)
    }
    fun cancel() { pending.value?.decision?.complete(false) }
}

// The paired agent is resolved on the phone. Other clients can still submit partial labels.
private val Agent.requiresMealNutrients get() = name == "ChatGPT"
private val mealNutrients = mapOf(
    "fiber_g" to "Dietary fibre in grams for the whole serving.",
    "sodium_mg" to "Sodium in milligrams for the whole serving. Convert salt to sodium first."
)
private const val nutrientInstructions =
    "Require fiber_g (g) and sodium_mg (mg) per serving. Prefer labels or estimate from portions, ingredients and salt. " +
    "Ask if unclear. Never use zero for unknown. Show both. Label estimates. " +
    "Confirm estimated portions, macros and nutrients unless already approved."

private fun Definition.forAgent(agent: Agent): Definition {
    if (!agent.requiresMealNutrients || (name != "log_nutrition" && name != "get_meal_preview")) return this
    val saving = name == "log_nutrition"
    val instructions = if (saving) {
        "Log a requested meal or drink in Health Connect. Include fiber_g and sodium_mg. Label and confirm estimates unless already approved. " +
        "Use consumed_at and known caffeine_mg or beverage_profile when available. Caffeine is automatic. Never add log_caffeine_event for the same drink. " +
        "Use the same entry_id and check get_meal_diary before retrying."
    } else {
        "Preview a meal or drink without saving. Show automatic caffeine estimates, portion, calories and macros. For previews, fiber_g (g) and sodium_mg (mg) " +
        "are optional. Leave unknown values out. When preparing a log, include both for the whole serving " +
        "using labels or estimates based on ingredients, portions and salt. Label estimates and confirm " +
        "them before saving unless already approved."
    }
    val properties = JsonObject(schema.properties.orEmpty().mapValues { (key, field) ->
        val unit = mealNutrients[key] ?: return@mapValues field
        JsonObject(field.jsonObject + ("description" to JsonPrimitive(unit)))
    })
    val required = if (saving) (schema.required.orEmpty() + mealNutrients.keys).distinct() else schema.required
    return copy(description = instructions, schema = ToolSchema(properties = properties, required = required))
}

internal class PhoneRouter(
    private val agents: () -> List<Agent>,
    private val codes: LinkCodes,
    private val run: suspend (Agent, Command) -> JsonObject
) {
    private fun status(number: Int) = buildJsonObject { put("status", number) }
    suspend fun route(input: JsonObject): JsonObject {
        fun field(name: String) = (input[name] as? JsonPrimitive)?.contentOrNull
        val op = field("op")
        val id = if (op == "link") codes.consume(field("code") ?: "") else field("agent")
        val agent = agents().firstOrNull { it.id == id } ?: return status(401)
        if (op == "access") return status(200)
        if (op == "link") return buildJsonObject {
            put("status",200); put("agent",agent.id); put("write",agent.write)
        }
        val allowed = definitions.values.filter { agent.write || isReadTool(it.name) }
        if (op == "list") return buildJsonObject {
            put("status",200)
            putJsonArray("tools") {
                allowed.forEach { original ->
                    val def = original.forAgent(agent)
                    addJsonObject {
                        put("name",def.name); put("description",def.description)
                        put("inputSchema",Json.encodeToJsonElement(def.schema))
                        putJsonObject("annotations") {
                            put("readOnlyHint",isReadTool(def.name))
                            put("destructiveHint",def.name == "delete_nutrition_log")
                            put("idempotentHint",isReadTool(def.name))
                        }
                    }
                }
            }
        }
        val name = field("name") ?: return status(400)
        if (op != "call" || allowed.none { it.name == name }) return status(403)
        val args = input["arguments"] as? JsonObject ?: return status(400)
        val result = section {
            val command = try { parseCall(name,args,ZonedDateTime.now()) }
                catch (e: IllegalArgumentException) { throw BridgeFailure("INVALID_ARGUMENT",e.message ?: "Invalid input.") }
            // An older tool list may still advertise these fields as optional.
            if (agent.requiresMealNutrients && command is Command.Log &&
                (command.fiberGrams == null || command.sodiumMg == null)) {
                throw BridgeFailure("INVALID_ARGUMENT", "No meal saved. $nutrientInstructions")
            }
            run(agent,command)
        }
        return buildJsonObject {
            put("status",200); put("isError",toolFailed(result)); put("data",result)
        }
    }
}
