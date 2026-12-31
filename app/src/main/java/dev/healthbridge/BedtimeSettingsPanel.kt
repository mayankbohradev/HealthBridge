package dev.healthbridge

import android.content.Intent
import android.provider.Settings
import android.os.Build
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*

@Composable
internal fun BedtimeSettingsPanel(app: BridgeApp, forecast: @Composable () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(bedtimeEnabled(app)) }
    var exact by remember { mutableStateOf(ForecastAlarms.exact(app)) }
    val state by app.state.collectAsState()
    val testResult by ForecastAlarms.testStatus.collectAsState()
    var access by remember { mutableStateOf(hasUsageAccess(app)) }
    var settingsError by remember { mutableStateOf(false) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    var planRevision by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(app) {
        access = hasUsageAccess(app)
        val granted = ForecastAlarms.exact(app)
        // A normal resume must not overwrite a pending same-morning catch-up.
        if (granted && !exact) ForecastAlarms.sync(app,catchUp = true)
        exact = granted
        val job = scope.launch {
            while (isActive) {
                val now = ZonedDateTime.now()
                today = now.toLocalDate()
                val midnight = today.plusDays(1).atStartOfDay(now.zone)
                delay(Duration.between(now, midnight).toMillis().coerceAtLeast(1L))
            }
        }
        onPauseOrDispose { job.cancel() }
    }

    Panel("Bedtime") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Daily bedtime forecasts", Modifier.weight(1f), fontWeight = FontWeight.Medium)
            OneSwitch(checked = enabled, onCheckedChange = {
                setBedtimeEnabled(app, it)
                enabled = it
            }, modifier = Modifier.semantics { contentDescription = "Daily bedtime forecasts" })
        }
        Text("Use your sleep history, next alarm and screen activity to estimate bedtime. " +
            "Daily forecasts also enable automatic caffeine timing comparisons. Switch off to pause both.",
            color = slate, fontSize = 14.sp, lineHeight = 20.sp)
        if (enabled) {
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = mist)
            val running = state.phase == Phase.Online
            Text("Daily forecast alarms",fontWeight = FontWeight.Medium)
            Text(forecastHours.values.joinToString(" · ") { java.time.LocalTime.of(it,0).toString() },
                color=slate,fontSize=14.sp,lineHeight=20.sp)
            Text(when {
                !running -> "Start the MCP server to schedule the alarms."
                !exact -> "Allow alarms and reminders. Without access, the timer needs a running server and may be late."
                else -> "The alarms can wake HealthBridge and restart the server while locked. After a restart, unlock once. Stop the server to cancel all alarms."
            },color = slate,fontSize = 14.sp,lineHeight = 20.sp)
            if (!exact && Build.VERSION.SDK_INT >= 31) {
                TextButton(onClick = {
                    try {
                        app.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:" + app.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (_: Exception) { settingsError = true }
                }) { Text("Allow alarms and reminders") }
            } else if (running) {
                TextButton(onClick = { ForecastAlarms.test(app) }) { Text("Test forecast alarms") }
                if (testResult.isNotEmpty()) Text(testResult,color=slate,fontSize=14.sp,lineHeight=20.sp)
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = mist)
            key(today, access, planRevision) { forecast() }
            key(today) {
                BedPlanEditor(app, today) { planRevision++ }
            }
        }
        if (enabled || access) {
            HorizontalDivider(color = mist)
            ActionRow("Usage access", if (access) "Allowed · Manage in Settings" else "Optional · Open Settings") {
                settingsError = try {
                    app.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    false
                } catch (_: RuntimeException) { true }
            }
            Text(if (enabled) "Android grants access to app usage. HealthBridge only counts screen-on minutes " +
                "and time since interaction over the past two hours. No app names or content are saved."
                else "Usage access is still allowed in Android. You can turn it off in Settings.",
                color = slate, fontSize = 14.sp, lineHeight = 20.sp)
            if (settingsError) Text("Search Settings for Usage access, then select HealthBridge.",
                color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
        }
    }
}

@Composable
private fun BedPlanEditor(app: BridgeApp, date: LocalDate, onSaved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var plan by remember { mutableStateOf<JsonObject?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var loadFailed by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    LaunchedEffect(retry) {
        loadFailed = false
        try { plan = withContext(Dispatchers.IO) { app.wellnessStore.bedPlan(date) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { loadFailed = true }
    }
    HorizontalDivider(color = mist)
    val current = plan
    if (loadFailed) {
        ActionRow("Couldn’t read today’s plan", "Tap to retry") { retry++ }
    } else if (current == null) {
        Text("Loading today’s plan…", color = slate)
    } else if (!editing) {
        ActionRow("Today’s sleep plan", if (current.isEmpty()) "Add optional details" else "Saved on this phone · Edit") {
            saveFailed = false
            editing = true
        }
    } else {
        var bed by remember { mutableStateOf(current.str("plannedBedtime").orEmpty()) }
        var wake by remember { mutableStateOf(current.str("plannedWake").orEmpty()) }
        var sleepiness by remember { mutableStateOf(current.num("sleepiness")?.toInt()) }
        var mode by remember { mutableStateOf(current.str("bedtimeMode")?.toBooleanStrictOrNull()) }
        val draft = validatedBedPlan(bed, wake, sleepiness, mode)
        Text("Today’s sleep plan", Modifier.padding(top = 12.dp), fontWeight = FontWeight.Medium)
        Text("Optional. Use local 24-hour time, such as 23:30. Changes apply to the next forecast today.",
            color = slate, fontSize = 14.sp, lineHeight = 20.sp)
        PlanClockField("Planned bedtime", bed, !saving) { bed = it }
        PlanClockField("Planned wake time", wake, !saving) { wake = it }
        if (draft == null) Text("Use 18:00–05:59 for bedtime and 01:00–13:59 for wake time. Wake time must follow bedtime.",
            color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
        Text("Sleepiness · 1 alert to 5 very sleepy", Modifier.padding(top = 12.dp), fontSize = 14.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (level in 1..5) {
                FilterChip(selected = sleepiness == level, enabled = !saving,
                    onClick = { sleepiness = level.takeUnless { it == sleepiness } },
                    label = { Text(level.toString()) })
            }
        }
        Text("Is Bedtime mode on? This only records your answer.", color = slate, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (value in listOf(true, false)) {
                FilterChip(selected = mode == value, enabled = !saving,
                    onClick = { mode = value.takeUnless { it == mode } },
                    label = { Text(if (value) "On" else "Off") })
            }
        }
        if (saveFailed) Text("Couldn’t save your plan. Check phone storage and retry.",
            color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !saving && draft != null && draft != current, onClick = {
                if (draft != null && date == LocalDate.now()) {
                    saving = true
                    saveFailed = false
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                app.wellnessStore.saveBedPlan(date, draft)
                                bedtimeSettingChanges.update { it + 1 }
                            }
                            plan = draft
                            editing = false
                            onSaved()
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { saveFailed = true }
                        finally { saving = false }
                    }
                }
            }) { Text(if (saving) "Saving…" else if (draft?.isEmpty() == true) "Remove plan" else "Save plan") }
            TextButton(enabled = !saving, onClick = { editing = false }) { Text("Cancel") }
            TextButton(enabled = !saving, onClick = {
                bed = ""
                wake = ""
                sleepiness = null
                mode = null
            }) { Text("Clear") }
        }
    }
}

@Composable
private fun PlanClockField(label: String, value: String, enabled: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = onChange, singleLine = true, enabled = enabled,
        label = { Text(label) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
}
