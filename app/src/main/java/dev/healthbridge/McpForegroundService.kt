package dev.healthbridge

import android.annotation.SuppressLint
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.PowerManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock

class McpForegroundService : Service() {
    private val app get() = application as BridgeApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var serving: Job? = null
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val channel = "local-server"
    private val notificationId = 8080

    override fun onBind(intent: Intent?) = null

    private fun notification(ip: String?, ready: Boolean, link: String = "", approval: Boolean = false): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val stop = PendingIntent.getService(this, 1,
            Intent(this, McpForegroundService::class.java).setAction(STOP), flags)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), flags)
        return Notification.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_status)
            .setContentTitle(if (approval) "Review meal deletion" else if (ready) "HealthBridge is running" else "Starting HealthBridge")
            .setContentText(if (approval) "Tap to approve or deny on this phone" else "$link · ${ip ?: "127.0.0.1"}:8080")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(Notification.Action.Builder(null, "Stop Server", stop).build())
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == STOP) {
            ForecastAlarms.serverChanged(app,false)
            if (serving == null) stopSelf() else {
                app.state.value = ServerState(Phase.Stopping)
                serving?.cancel()
            }
            return START_NOT_STICKY
        }
        val trigger = action?.let(forecastTriggers::get)
        val alarm = trigger != null || action == ForecastAlarms.RESTORE
        val batch = intent?.getLongExtra(ForecastAlarms.BATCH,0L) ?: 0L
        // Recheck queued deliveries after Android or the user stops the server.
        val stale = alarm && (!ForecastAlarms.enabled(app) || !ForecastAlarms.exact(app))
        if (serving != null) {
            if (stale) return START_STICKY
            if (alarm && trigger?.diagnostic != true) {
                ForecastAlarms.sync(app)
                app.bedtime.wake()
            }
            if (trigger?.diagnostic == true && batch > 0) testForecasts(trigger,batch)
            return START_STICKY
        }
        try {
            notifications.createNotificationChannel(
                NotificationChannel(channel, "MCP server", NotificationManager.IMPORTANCE_LOW)
            )
            startForeground(notificationId, notification(app.wifi.value.takeIf { app.remote.lan.value }, false),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (_: Exception) {
            app.state.value = ServerState(error = "Could not start the service. Open HealthBridge and retry.")
            stopSelf()
            return START_NOT_STICKY
        }
        // A foreground-service PendingIntent must meet Android's startForeground
        // deadline even when a stale alarm is discarded. Never open a socket here.
        if (stale) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (alarm) ForecastAlarms.sync(app) else ForecastAlarms.serverChanged(app,true)
        if (trigger?.diagnostic == true && batch > 0) testForecasts(trigger,batch)
        app.state.value = ServerState(Phase.Starting)
        serving = scope.launch {
            var error: String? = null
            try {
                app.serverLock.withLock {
                    coroutineScope {
                        launch { PhoneTunnel(app).run() }
                        launch(Dispatchers.IO) { app.bedtime.run() }
                        combine(app.wifi, app.token, app.remote.lan) { ip, key, lan ->
                            (if (lan) ip else null) to key
                        }.distinctUntilChanged().collectLatest { (ip, _) -> serve(ip) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "Server could not start. Check port 8080 and try again."
            } finally {
                app.remote.deletion.cancel()
                stopForeground(STOP_FOREGROUND_REMOVE)
                app.state.value = ServerState(error = error)
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun testForecasts(trigger: ForecastTrigger, batch: Long) {
        val stages = diagnosticGroups(android.os.Build.VERSION.SDK_INT)[trigger] ?: return
        stages.forEach { testForecast(it,batch) }
    }

    private fun testForecast(stage: String, batch: Long) {
        fun locked() = getSystemService(KeyguardManager::class.java).isDeviceLocked &&
            !getSystemService(PowerManager::class.java).isInteractive
        if (!ForecastAlarms.currentTest(app,batch)) return
        scope.launch {
            // Both the receiver and the result run on Main. A brief unlock invalidates
            // the test even if the screen is off again when the read finishes.
            var stayedLocked = locked()
            val monitor = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) { stayedLocked = false }
            }
            val events = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_USER_PRESENT) }
            val result = try {
                ContextCompat.registerReceiver(app,monitor,events,ContextCompat.RECEIVER_NOT_EXPORTED)
                try {
                    withContext(Dispatchers.IO) { app.bedtime.testForecast(stage,batch,::locked) }
                } finally {
                    app.unregisterReceiver(monitor)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ForecastCheck(false,false)
            }
            ForecastAlarms.testResult(app,stage,batch,result.passed,stayedLocked && result.locked && locked())
        }
    }

    // A new token or Wi-Fi address closes old SSE sessions and rebuilds the host allowlist.
    @SuppressLint("WakelockTimeout")
    @Suppress("DEPRECATION")
    private suspend fun serve(ip: String?) {
        app.state.value = ServerState(Phase.Starting)
        val power = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HealthBridge:server")
        val wifi = applicationContext.getSystemService(WifiManager::class.java)
            ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "HealthBridge:wifi")
        val server = McpServerManager({ app.token.value }, app::execute, app.requests::record)
        power.acquire()
        try {
            if (ip != null) wifi?.acquire()
            withContext(Dispatchers.IO) { server.start(if (ip == null) "127.0.0.1" else "0.0.0.0", 8080, ip) }
            app.state.value = ServerState(Phase.Online)
            combine(app.remote.link, app.remote.deletion.pending) { link, approval ->
                link to approval
            }.collect { (link, approval) ->
                notifications.notify(notificationId, notification(ip, true, link, approval != null))
            }
        } finally {
            try {
                withContext(NonCancellable + Dispatchers.IO) { server.stop() }
            } finally {
                try {
                    if (wifi?.isHeld == true) wifi.release()
                } finally {
                    power.release()
                }
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val STOP = "dev.healthbridge.STOP"
    }
}
