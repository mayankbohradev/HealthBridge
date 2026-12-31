package dev.healthbridge

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.os.*
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import java.time.format.DateTimeFormatter

private val mono = FontFamily.Monospace
private val clockFormat = DateTimeFormatter.ofPattern("HH:mm:ss")
private const val forward = "adb forward tcp:8080 tcp:8080"

internal fun batteryMessage(exempt: Boolean) = if (exempt) {
    "Battery optimization is off for HealthBridge."
} else {
    "Battery optimization is on. Wi-Fi may pause while idle."
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { OneTheme { Dashboard(application as BridgeApp) } }
    }

    private fun copy(value: String, sensitive: Boolean = false) {
        val clip = ClipData.newPlainText("HealthBridge", value)
        if (sensitive) clip.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
    }

    @Composable
    private fun Dashboard(app: BridgeApp) {
        val server by app.state.collectAsStateWithLifecycle()
        val lan by app.remote.lan.collectAsStateWithLifecycle()
        PendingDeletion(app.remote.deletion)
        val wifi by app.wifi.collectAsStateWithLifecycle()
        val token by app.token.collectAsStateWithLifecycle()
        val entries by app.requests.entries.collectAsStateWithLifecycle()
        var samsung by remember { mutableStateOf("Checking") }
        var samsungHint by remember { mutableStateOf<String?>(null) }
        var connect by remember { mutableStateOf("Checking") }
        var connectHint by remember { mutableStateOf<String?>(null) }
        var vitalAccess by remember { mutableStateOf(emptySet<String>()) }
        var coverage by remember { mutableStateOf<String?>(null) }
        var checking by remember { mutableStateOf(false) }
        var background by remember { mutableStateOf(false) }
        var battery by remember { mutableStateOf("") }
        var reveal by remember { mutableStateOf(false) }
        var rotate by remember { mutableStateOf(false) }
        var notice by remember { mutableStateOf<String?>(null) }
        var refreshing by remember { mutableIntStateOf(0) }
        val scope = rememberCoroutineScope()

        fun toggle(run: Boolean) {
            notice = null
            val intent = Intent(this, McpForegroundService::class.java)
            try {
                if (run) startForegroundService(intent)
                else startService(intent.setAction(McpForegroundService.STOP))
            } catch (_: Exception) {
                notice = "Could not change the service. Reopen HealthBridge and retry."
            }
        }

        val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            toggle(true)
            if (!it) notice = "Notifications are off. Stop the server here or enable notifications in Settings."
        }
        val nutrition = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
            refreshing++
        }
        fun askConnect(permissions: Set<String>) {
            try {
                if (!app.connect.available()) {
                    connectHint = "Install or update Health Connect and retry."
                } else nutrition.launch(permissions)
            } catch (_: Exception) {
                connectHint = "Open Health Connect settings to review permissions."
            }
        }
        LifecycleResumeEffect(refreshing) {
            app.remote.deletion.expire()
            battery = batteryMessage(getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName))
            val job = scope.launch {
                launch {
                    try {
                        samsung = app.samsung.status()
                        samsungHint = when (samsung) {
                            "Granted" -> null
                            "Tools ready" -> "Optional Samsung nutrition access is off. Meals use Health Connect."
                            else -> "Grant additional activity, goals and hydration access here. Meals use Health Connect."
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        samsung = "Check setup"
                        samsungHint = (e as? BridgeFailure)?.hint ?: "Open Samsung Health and check Developer Mode for Data Read."
                    }
                }
                launch {
                    try {
                        background = false
                        vitalAccess = emptySet()
                        coverage = null
                        if (!app.connect.available()) {
                            connect = "Unavailable"
                            connectHint = "Install or update Health Connect."
                        } else {
                            val grants = app.connect.granted()
                            vitalAccess = grants.intersect(vitalPermissions.values.toSet())
                            coverage = null
                            val required = app.connect.permissions
                            connect = when {
                                grants.containsAll(required) -> "Granted"
                                grants.intersect(required).isEmpty() -> "Not granted"
                                else -> "Partial"
                            }
                            background = app.connect.hasRead(grants) && app.connect.backgroundSupported() && app.connect.background !in grants
                            connectHint = if (connect == "Partial") "Allow both reading and writing for daily totals." else null
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { connect = "Check setup"; connectHint = "Open Health Connect and review app permissions." }
                }
            }
            onPauseOrDispose { job.cancel(); reveal = false }
        }
        DisposableEffect(reveal) {
            if (reveal) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
        }

        if (rotate) AlertDialog(
            onDismissRequest = { rotate = false },
            title = { Text("Replace bearer token?") },
            text = { Text("Connected clients will need the new token. Open sessions will close.") },
            confirmButton = { TextButton(onClick = { reveal = false; app.regenerate(); rotate = false }) { Text("Regenerate") } },
            dismissButton = { TextButton(onClick = { rotate = false }) { Text("Cancel") } }
        )

        var tools by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        if(tools) {
            androidx.activity.compose.BackHandler { tools=false }
            ToolList { tools=false }
            return
        }
        val running=server.phase==Phase.Online || server.phase==Phase.Starting
        val link by app.remote.link.collectAsStateWithLifecycle()
        val agents by app.remote.agents.collectAsStateWithLifecycle()
        val summary=when {
            !running -> "Server off"
            link=="Connected" -> "Connected · ${agents.size} active "+if(agents.size==1)"agent" else "agents"
            else -> "Server on · Local access"
        }
        OnePage("HealthBridge",summary) {
                Surface(shape=RoundedCornerShape(25.dp),
                    color=if(running)Color(0xFF2462DD) else MaterialTheme.colorScheme.surface,
                    contentColor=if(running)Color.White else ink) {
                    Row(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=9.dp),
                        verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("MCP server",fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                            Text(when(server.phase) {
                                Phase.Off -> "Stopped"
                                Phase.Starting -> "Starting…"
                                Phase.Online -> "Running"
                                Phase.Stopping -> "Stopping…"
                            },fontSize=14.sp,color=if(running)Color.White else slate)
                        }
                        OneSwitch(checked=running,highlight=running,enabled=server.phase!=Phase.Stopping,
                            modifier=Modifier.semantics{contentDescription="Run MCP server"},onCheckedChange={start->
                                if(start && Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
                                    notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                                else toggle(start)
                            })
                    }
                }
                (server.error ?: notice)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Panel("Remote access") {
                    GatewayPanel(app.remote,server.phase == Phase.Online,::copy) { tools=true }
                }
                Panel("Local access") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Allow unencrypted Wi-Fi",Modifier.weight(1f),fontSize=14.sp)
                        OneSwitch(checked=lan,onCheckedChange=app.remote::setLan,modifier=Modifier.semantics { contentDescription="Allow unencrypted Wi-Fi" })
                    }
                    Text(if(lan)"HTTP can expose your key and data. Use a trusted network only." else "Only this phone and USB can use local access.",color=slate,fontSize=14.sp,lineHeight=19.sp)
                    val localIp = wifi.takeIf { lan }
                    val url = "http://${localIp ?: "127.0.0.1"}:8080/mcp"
                    CopyLine(if (localIp == null) "Phone and USB" else "Wi-Fi endpoint", url) { copy(url) }
                    CopyLine("ADB forward", forward) { copy(forward) }
                    HorizontalDivider(color = mist, modifier = Modifier.padding(vertical = 8.dp))
                    CopyLine("Bearer token", if (reveal) token else "•••• •••• •••• ••••") { copy(token, true) }
                    Row {
                        TextButton(onClick = { reveal = !reveal }) { Text(if (reveal) "Hide" else "Reveal") }
                        TextButton(onClick = { rotate = true }) { Text("Regenerate") }
                    }
                }
                Panel("Health access") {
                    Access("Samsung Health", samsung, samsungHint, "Grant Samsung Health Read Permissions") {
                        scope.launch {
                            try {
                                samsungHint = null
                                app.samsung.request(this@MainActivity)
                                refreshing++
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) {
                                samsungHint = (e as? BridgeFailure)?.hint ?: "Check Developer Mode for Data Read and retry."
                            }
                        }
                    }
                    HorizontalDivider(color = mist, modifier = Modifier.padding(vertical = 12.dp))
                    Text("Optional Samsung data",fontWeight=FontWeight.Medium)
                    Text("Clinical readings are available to connected clients when granted. Profile, GPS and Samsung food history require agent access and stay off local HTTP.",fontSize=13.sp)
                    for ((label, ids) in listOf("Clinical measurements" to clinicalAccess, "Profile and exercise routes" to identityAccess)) {
                        TextButton(onClick = {
                            scope.launch {
                                try {
                                    samsungHint = null
                                    app.samsung.requestOptional(this@MainActivity, ids)
                                    refreshing++
                                } catch (e: CancellationException) { throw e }
                                catch (e: Exception) { samsungHint = (e as? BridgeFailure)?.hint ?: "Check Samsung Health access." }
                            }
                        }) { Text(label) }
                    }
                    HorizontalDivider(color = mist, modifier = Modifier.padding(vertical = 12.dp))
                    Access("Health Connect", connect, connectHint, "Grant Health Connect Nutrition Permissions") {
                        askConnect(app.connect.permissions)
                    }
                    HorizontalDivider(color = mist, modifier = Modifier.padding(vertical = 12.dp))
                    Access("Nightly vitals",readStatus(vitalAccess.size,3,true),
                        "Optional Health Connect reads for connected clients. Available records depend on the source app.",
                        "Review vital sign permissions") { askConnect(vitalPermissions.values.toSet()) }
                    vitalPermissions.forEach { (id,permission) ->
                        Row(Modifier.fillMaxWidth().padding(vertical=5.dp)) {
                            Text(vitalLabels.getValue(id),Modifier.weight(1f),fontSize=14.sp)
                            BadgeText(if(permission in vitalAccess) "Granted" else "Off",permission in vitalAccess)
                        }
                    }
                    TextButton(enabled=!checking && vitalAccess.isNotEmpty(),onClick={
                        checking=true
                        scope.launch {
                            try { coverage=app.connect.checkVitalCoverage() }
                            finally { checking=false }
                        }
                    }) { Text(if(checking) "Checking records…" else "Check last 28 days") }
                    coverage?.let { Text(it,fontSize=13.sp,lineHeight=19.sp,color=slate) }
                    Text("Wellness reports and approved check-ins stay encrypted on this phone. Connected clients can request them.",fontSize=13.sp,lineHeight=19.sp)
                    if (background) TextButton(onClick = { askConnect(setOf(app.connect.background)) }) {
                        Text("Allow background health reads")
                    }
                    TextButton(onClick = {
                        try { startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) }
                        catch (_: ActivityNotFoundException) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
                    }) { Text("Health Connect settings") }
                }
                BedtimeSettingsPanel(app) { BedtimeSummary(app) }
                CaffeinePanel(app)
                Panel("Recent requests") {
                    if (entries.isEmpty()) Text("Your last 10 tool calls will appear here.", color = slate, fontSize = 14.sp)
                    entries.forEach { item ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(item.time.format(clockFormat), fontFamily = mono, fontSize = 11.sp, color = slate)
                            Text(item.name, Modifier.weight(1f), fontSize = 13.sp, fontFamily = mono)
                            BadgeText(item.result, item.result == "OK")
                        }
                    }
                }
                Panel("About") {
                    ActionRow("Privacy and permissions","HealthBridge "+BuildConfig.VERSION_NAME) {
                        startActivity(Intent(this@MainActivity, PrivacyActivity::class.java))
                    }
                    HorizontalDivider(color=mist)
                    Text(battery,color=slate,fontSize=14.sp,modifier=Modifier.padding(vertical=12.dp))
                }
        }
    }
}

@Composable private fun CopyLine(label: String, value: String, onCopy: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 13.sp, color = slate)
            Text(value, fontSize = 13.sp, lineHeight = 19.sp, fontFamily = mono)
        }
        TextButton(onClick = onCopy, modifier = Modifier.semantics { contentDescription = "Copy $label" }) { Text("Copy") }
    }
}

@Composable private fun BadgeText(label: String, good: Boolean) {
    Text(label,color=if(good)accent else slate,fontSize=14.sp,lineHeight=19.sp)
}

@Composable private fun Access(name: String, status: String, hint: String?, button: String, launch: () -> Unit) {
    Row(Modifier.padding(vertical=8.dp),verticalAlignment = Alignment.CenterVertically) {
        Text(name, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        BadgeText(status, status == "Granted" || status == "Tools ready")
    }
    hint?.let { Text(it, fontSize = 13.sp, color = slate, lineHeight = 18.sp, modifier = Modifier.padding(top = 5.dp)) }
    Spacer(Modifier.height(8.dp))
    TextButton(onClick = launch, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
        Text(button, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

class PrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OneTheme {
                OnePage("Privacy","How HealthBridge uses your data",back={finish()}) {
                    Panel("Health access") {
                        Spacer(Modifier.height(6.dp))
                        Text("Samsung Health supplies read-only activity, sleep, body measurements and vital signs. Samsung nutrition access is read-only. Meal lists and totals come from Health Connect.")
                        Spacer(Modifier.height(14.dp))
                        Text("Optional Health Connect reads provide HRV, resting pulse and breathing rate. HealthBridge can estimate caffeine and save it in the meal. Saved beverage profiles and caffeine-free days require approval. HealthBridge stores approved wellness logs and calculated reports encrypted on this device. Connected agents can retrieve them.")
                        Text("Health Connect write access lets a connected client add meals and remove entries this app wrote. Optional background access lets it read granted data while the dashboard is closed.")
                        Spacer(Modifier.height(14.dp))
                        Text("The optional encrypted tunnel connects to your Cloudflare gateway. Cloudflare terminates TLS and processes requests and results. The gateway stores OAuth credentials and grants, without saving health records. Connected AI providers may retain data.")
                        Spacer(Modifier.height(14.dp))
                        Text("Give each agent its own read-only key. Allow changes only for trusted agents. You must approve deletions on this phone. Revoke the agent to disable its keys and OAuth grants.")
                        Spacer(Modifier.height(14.dp))
                        Text("The local token allows health reads and meal changes. Wellness logs still need phone approval. Enabling Wi-Fi exposes an unencrypted HTTP service. Use a trusted network only.")
                        Spacer(Modifier.height(14.dp))
                        Text("The token stays in private app storage. The ten most recent call times, tool names and outcomes stay in memory. Wellness archives are separate from this request history.")
                        Spacer(Modifier.height(14.dp))
                        Text("Stop the service to disconnect clients. Regenerate the token to replace it. Revoke health permissions in the provider apps. Removing HealthBridge does not undo previously shared data.")
                        TextButton(onClick = { finish() },modifier=Modifier.fillMaxWidth()) { Text("Done") }
                    }
                }
            }
        }
    }
}
