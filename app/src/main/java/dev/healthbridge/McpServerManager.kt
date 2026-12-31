package dev.healthbridge

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.response.*
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.mcpStreamableHttp
import io.modelcontextprotocol.kotlin.sdk.types.*
import java.security.MessageDigest
import java.time.ZonedDateTime
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.time.Duration.Companion.minutes

internal class BridgeFailure(val code: String, val hint: String) : RuntimeException(hint)

internal fun failure(code: String, message: String) = buildJsonObject {
    putJsonObject("error") { put("code", code); put("message", message) }
}

internal suspend fun section(block: suspend () -> JsonObject): JsonObject = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (ex: BridgeFailure) {
    failure(ex.code, ex.hint)
} catch (_: SecurityException) {
    failure("PERMISSION_DENIED", "Check health permissions on the phone and retry.")
} catch (_: Exception) {
    failure("PROVIDER_UNAVAILABLE", "Check the health app, permissions and connection on the phone.")
}

// Check the receiving socket, independent of the client-supplied Host header.
internal fun allowedDestination(address: String, wifi: String?): Boolean =
    address == "127.0.0.1" || address == "::1" || address == "0:0:0:0:0:0:0:1" || address == wifi

internal fun toolFailed(result: JsonObject): Boolean {
    if ("error" in result) return true
    if ("recordId" in result) return false
    val sections = result.values.filterIsInstance<JsonObject>()
    return sections.isNotEmpty() && sections.all { "error" in it }
}

internal class McpServerManager(
    private val token: () -> String,
    private val dispatch: suspend (Command) -> JsonObject,
    private val log: (String, String) -> Unit
) {
    private var shutdown: (() -> Unit)? = null

    // The service serializes start and stop off the main thread.
    fun start(host: String, port: Int, wifi: String?): Int {
        check(shutdown == null)
        val allowed = listOfNotNull("localhost", "127.0.0.1", "[::1]", wifi)
        val engine = embeddedServer(CIO, host = host, port = port) {
            intercept(ApplicationCallPipeline.Setup) {
                val authorization = call.request.headers.getAll(HttpHeaders.Authorization)?.singleOrNull()
                val secret = token()
                if (secret.isBlank() || authorization == null || !MessageDigest.isEqual(
                        "Bearer $secret".toByteArray(), authorization.toByteArray())) {
                    call.response.header(HttpHeaders.WWWAuthenticate, "Bearer")
                    call.respondText("Unauthorized", status = HttpStatusCode.Unauthorized)
                    finish()
                } else if (!allowedDestination(call.request.local.localAddress, wifi)) {
                    call.respondText("Unpublished interface", status = HttpStatusCode.Forbidden)
                    finish()
                }
            }
            mcpStreamableHttp(
                path = "/mcp", allowedHosts = allowed, allowedOrigins = allowed.map { "http://$it" },
                sessionIdleTimeout = 15.minutes, maxSessions = 16
            ) { newSession() }
        }
        shutdown = { engine.stop(200, 1500) }
        try {
            engine.start(wait = false)
            return runBlocking { withTimeout(10000) { engine.engine.resolvedConnectors().first().port } }
        } catch (e: Exception) {
            stop()
            throw e
        }
    }

    fun stop() {
        val close = shutdown
        shutdown = null
        close?.invoke()
    }

    private fun newSession() = Server(
        Implementation(name = "HealthBridge", version = BuildConfig.VERSION_NAME),
        ServerOptions(capabilities = ServerCapabilities(tools = ServerCapabilities.Tools(listChanged = false))),
        instructionsProvider = { summaryInstructions }
    ).apply {
        for (def in definitions.values) {
            val write = !isReadTool(def.name)
            addTool(
                name = def.name, description = def.description, inputSchema = def.schema,
                toolAnnotations = ToolAnnotations(readOnlyHint = !write, destructiveHint = def.name == "delete_nutrition_log",
                    idempotentHint = !write, openWorldHint = false)
            ) { request ->
                val out = section {
                    val command = try {
                        parseCall(def.name, request.arguments ?: buildJsonObject {}, ZonedDateTime.now())
                    } catch (e: IllegalArgumentException) {
                        throw BridgeFailure("INVALID_ARGUMENT", e.message ?: "Check tool arguments.")
                    }
                    dispatch(command)
                }
                val failed = toolFailed(out)
                val partial = "totalsError" in out || out.values.any { it is JsonObject && "error" in it }
                log(def.name, if (failed) "Failed" else if (partial) "Partial" else "OK")
                CallToolResult(content = listOf(TextContent(out.toString())), structuredContent = out, isError = failed)
            }
        }
    }
}
