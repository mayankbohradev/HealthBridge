package dev.healthbridge

import android.annotation.SuppressLint
import android.app.*
import android.content.Intent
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
            MorningAlarm.serverChanged(app,false)
            if (serving == null) stopSelf() else {
                app.state.value = ServerState(Phase.Stopping)
                serving?.cancel()
            }
            return START_NOT_STICKY
        }
        val alarm = action == MorningAlarm.WAKE || action == MorningAlarm.CHECK
        // Recheck queued deliveries after Android or the user stops the server.
        val stale = alarm && (!MorningAlarm.enabled(app) || !MorningAlarm.exact(app))
        if (serving != null) {
            if (stale) return START_STICKY
            if (action == MorningAlarm.WAKE) {
                MorningAlarm.sync(app)
                app.bedtime.wake()
            }
            if (action == MorningAlarm.CHECK) testMorning()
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
        if (alarm) MorningAlarm.sync(app) else MorningAlarm.serverChanged(app,true)
        if (action == MorningAlarm.CHECK) testMorning()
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

    private fun testMorning() {
        val locked = getSystemService(KeyguardManager::class.java).isDeviceLocked
        val screenOff = !getSystemService(PowerManager::class.java).isInteractive
        scope.launch(Dispatchers.IO) {
            val success = try {
                app.bedtime.testMorning()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { false }
            if (!MorningAlarm.enabled(app)) return@launch
            val result = when {
                !success -> "Alarm received. Check sleep access and history."
                locked && screenOff -> "Alarm and forecast passed while locked."
                else -> "Alarm and forecast passed. Lock the phone for the next test."
            }
            MorningAlarm.testStatus.value = result
            // Store only the diagnostic outcome. Never log the prediction or sensor data.
            getSharedPreferences("morning-alarm",MODE_PRIVATE).edit()
                .putLong("testedAt",System.currentTimeMillis()).putBoolean("passed",success)
                .putBoolean("locked",locked).putBoolean("screenOff",screenOff).apply()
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
