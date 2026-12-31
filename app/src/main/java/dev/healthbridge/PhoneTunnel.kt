package dev.healthbridge

import android.net.ConnectivityManager
import android.net.Network
import java.io.Closeable
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Semaphore
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

// The default route can appear before registration returns. Do not lose that event.
internal suspend fun waitForRoute(register: (() -> Unit) -> Closeable) {
    val ready = CompletableDeferred<Unit>()
    register { ready.complete(Unit) }.use { ready.await() }
}

// This socket only accepts the fixed HealthBridge envelope. It cannot relay raw HTTP or open ports.
internal class PhoneTunnel(private val app: BridgeApp) {
    private val remote = app.remote
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).connectTimeout(12,TimeUnit.SECONDS)
        .readTimeout(18,TimeUnit.SECONDS).pingInterval(25,TimeUnit.SECONDS).build()
    private val slots = Semaphore(10)
    private val router = PhoneRouter({ remote.agents.value }, remote.codes) { agent, command ->
        app.executeFrom(agent,command)
    }

    suspend fun run(): Unit = withContext(Dispatchers.IO) {
        try {
            remote.enabled.collectLatest { on ->
                if (!on) {
                    remote.link.value = "Disconnected"
                    return@collectLatest
                }
                var backoff = 1L
                while (isActive) {
                    if (waitIfOffline()) backoff = 1
                    ensureActive()
                    remote.link.value = "Connecting…"
                    val verified = try {
                        connect()
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { false }
                    if (verified) backoff = 1
                    remote.link.value = "Retrying in ${backoff}s"
                    delay(backoff * 1000 + Random.nextLong(500))
                    backoff = minOf(60,backoff * 2)
                }
            }
        } finally {
            remote.link.value = "Disconnected"
            client.dispatcher.cancelAll()
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    // Do not poll the gateway with no network. Only observe a route; never request one.
    private suspend fun waitIfOffline(): Boolean {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        return try {
            if (manager.activeNetwork != null) return false
            remote.link.value = "Waiting for network"
            waitForRoute { ready ->
                val callback = object : ConnectivityManager.NetworkCallback() {
                    // An available route can still be blocked for this app.
                    override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                        if (!blocked) ready()
                    }
                }
                manager.registerDefaultNetworkCallback(callback)
                Closeable { manager.unregisterNetworkCallback(callback) }
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            // If Android rejects registration, keep the normal bounded backoff.
            false
        }
    }

    private suspend fun connect(): Boolean = coroutineScope {
        val disconnected = CompletableDeferred<Unit>()
        val scope = CoroutineScope(currentCoroutineContext() + SupervisorJob(coroutineContext.job))
        val verified = AtomicBoolean(false)
        val probe = Agent("Connection check","hb2_"+newToken(),false)
        val request = Request.Builder().url(remote.endpoint+"/device")
            .header("Authorization","Bearer "+remote.deviceKey).build()
        val ws = client.newWebSocket(request, object:WebSocketListener() {
            override fun onOpen(webSocket:WebSocket,response:Response) {
                scope.launch {
                    try {
                        remote.link.value = "Verifying…"
                        verify(probe)
                        ensureActive()
                        verified.set(true)
                        remote.link.value = "Connected"
                    } catch (_: Exception) { disconnected.complete(Unit) }
                }
            }
            override fun onMessage(webSocket:WebSocket,text:String) {
                if (text.length > 24000 || !slots.tryAcquire()) {
                    disconnected.complete(Unit)
                    return
                }
                scope.launch {
                    try {
                        val input = Json.parseToJsonElement(text).jsonObject
                        val id = input.getValue("id").jsonPrimitive.content
                        if (!remote.enabled.value) return@launch
                        val op = input["op"]?.jsonPrimitive?.content
                        val check = input["agent"]?.jsonPrimitive?.content == probe.id
                        val reply = when {
                            check && op=="list" && !verified.get() -> PhoneRouter({listOf(probe)},LinkCodes()) { _,_ ->
                                error("Discovery only")
                            }.route(input)
                            !verified.get() -> buildJsonObject { put("status",503) }
                            else -> router.route(input)
                        }
                        if (op=="call" && reply["status"]?.jsonPrimitive?.intOrNull==200) {
                            val name = input.getValue("name").jsonPrimitive.content
                            val agent = remote.agents.value.firstOrNull { it.id == input["agent"]?.jsonPrimitive?.content }
                            val data = reply.getValue("data").jsonObject
                            val state = when {
                                toolFailed(data) -> "Failed"
                                "totalsError" in data || data.values.any { it is JsonObject && "error" in it } -> "Partial"
                                else -> "OK"
                            }
                            app.requests.record("${agent?.name ?: "Remote"} · $name",state)
                        }
                        ensureActive()
                        if(remote.enabled.value) {
                            val output = JsonObject(reply+("id" to JsonPrimitive(id))).toString()
                            if(!webSocket.send(if (output.length<=510000) output else
                                buildJsonObject { put("id",id);put("status",502) }.toString())) disconnected.complete(Unit)
                        }
                    } catch (e:CancellationException) { throw e }
                    catch (_: Exception) { disconnected.complete(Unit) }
                }.invokeOnCompletion { slots.release() }
            }
            override fun onClosing(webSocket:WebSocket,code:Int,reason:String) {
                webSocket.close(1000,null)
                disconnected.complete(Unit)
            }
            override fun onClosed(webSocket:WebSocket,code:Int,reason:String) { disconnected.complete(Unit) }
            override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?) { disconnected.complete(Unit) }
        })
        try {
            disconnected.await()
            verified.get()
        } finally {
            ws.cancel()
            scope.cancel()
        }
    }

    private suspend fun verify(probe:Agent) {
        // A transient grant can list schemas only, even if the provider reuses it.
        val message = """{"jsonrpc":"2.0","method":"tools/list","params":{},"id":1}"""
        val request=Request.Builder().url(remote.endpoint+"/mcp").header("Authorization","Bearer "+probe.key)
            .header("Accept","application/json, text/event-stream")
            .post(message.toRequestBody("application/json".toMediaType())).build()
        suspendCancellableCoroutine<Unit> { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: java.io.IOException) {
                    continuation.resumeWith(Result.failure(e))
                }
                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching {
                        response.use {
                            check(it.code == 200)
                            val result = Json.parseToJsonElement(it.body.string()).jsonObject.getValue("result").jsonObject
                            val names = result.getValue("tools").jsonArray.map { tool ->
                                tool.jsonObject.getValue("name").jsonPrimitive.content
                            }
                            check(knownReadCatalog(names))
                        }
                    })
                }
            })
        }
    }
}

internal fun knownReadCatalog(names:List<String>):Boolean {
    val all=definitions.keys.filter(::isReadTool).toSet()
    val got=names.toSet()
    // A gateway rollback can limit discovery to the original five reads.
    return got.size==names.size && (got==all || got==all-"get_bedtime_forecast" || got==all-caffeineInsightNames-"get_beverage_profiles"-"get_bedtime_forecast" || got==all-"get_bedtime_forecast"-"get_weekly_summary" || got==all-"get_weekly_summary" || got==all-wellnessNames-"get_weekly_summary" || got==all-wellnessNames-catalog.keys)
}
