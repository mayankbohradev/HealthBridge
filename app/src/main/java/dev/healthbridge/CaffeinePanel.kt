package dev.healthbridge

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal fun cutoffDateLabel(item:JsonObject, today:LocalDate):String? =
    item.str("cutoffAt")?.let { OffsetDateTime.parse(it).toLocalDate() }
        ?.takeIf { it != today }?.format(DateTimeFormatter.ofPattern("d MMM"))

@Composable internal fun CaffeinePanel(app:BridgeApp) {
    val scope=rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf<List<JsonObject>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    Panel("Caffeine") {
        Text("Meal logs include recognised drinks. A saved recipe replaces the standard estimate.",color=slate,fontSize=14.sp,lineHeight=20.sp)
        summary?.let { (window,remaining) ->
            HorizontalDivider(Modifier.padding(vertical=14.dp),color=mist)
            val today=LocalDate.now()
            val times=window.getValue("cutoffs").jsonObject
            val learning=window.getValue("learning").jsonObject
            Text("Personalized cutoff · 100 mg",color=slate,fontSize=14.sp)
            Text(window.str("cutoff") ?: if (window.str("noWindow")=="true") "No window" else "Unavailable",
                fontSize=32.sp,fontWeight=FontWeight.SemiBold)
            cutoffDateLabel(window,today)?.let { Text(it,color=slate,fontSize=14.sp) }
            if (window.str("status")=="closed") Text("Window closed",color=slate,fontSize=14.sp)
            Row(Modifier.fillMaxWidth().padding(vertical=14.dp),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                for ((key,title) in listOf("goal" to "Goal","forecast" to "Forecast")) {
                    val item=times.getValue(key).jsonObject
                    Column(Modifier.weight(1f)) {
                        Text("$title cutoff",color=slate,fontSize=13.sp)
                        Text(item.str("cutoff") ?: "—",fontSize=22.sp,fontWeight=FontWeight.SemiBold)
                        cutoffDateLabel(item,today)?.let { Text(it,color=slate,fontSize=13.sp) }
                        Text(item.str("bedtime")?.let { "Bedtime $it" } ?: "Unavailable",color=slate,fontSize=13.sp)
                    }
                }
            }
            val n=learning.num("pairedNights")?.toInt() ?: 0
            val learned=learning.num("adjustmentMinutes")?.toInt() ?: 0
            val progress=when (learning.str("status")) {
                "disabled" -> "Turn on bedtime predictions to learn from sleep."
                "unavailable","stale" -> "Learning paused. Check sleep and nutrition access."
                "active" -> "Learned adjustment · $learned min earlier"
                "needs_variation" -> "Waiting for a mix of intake times"
                "no_consistent_pattern" -> "No consistent pattern yet"
                else -> "Learning · $n of 28 paired nights"
            }
            Text(progress,fontSize=15.sp,fontWeight=FontWeight.Medium)
            Text(remaining.num("remainingMg")?.let { "$it mg left from logged intake" } ?: "Remaining caffeine unknown",
                color=slate,fontSize=14.sp,modifier=Modifier.padding(top=6.dp))
            Text(window.str("note").orEmpty(),color=slate,fontSize=13.sp,lineHeight=18.sp)
        }
        message?.let { Text(it,fontSize=14.sp,color=slate) }
        TextButton(enabled=!checking,onClick={
            checking=true
            message=null
            scope.launch {
                try {
                    summary=withContext(Dispatchers.IO){
                        val args=JsonObject(emptyMap())
                        val q=wellnessCommand(definitions.getValue("get_caffeine_data_quality"),args,ZonedDateTime.now())
                        val data=app.snapshot(q,app.wellnessStore.logs())
                        listOf("get_caffeine_window","get_caffeine_remaining").map{caffeineInsights(it,data,args)}
                    }
                    if(summary?.get(1)?.str("nutritionSource") !in setOf("available","no records"))
                        message="Health Connect intake unavailable. Check nutrition access."
                } catch(e:CancellationException){throw e}
                catch(_:Exception){ summary=null;message="Could not read caffeine data. Check app access and try again." }
                finally { checking=false }
            }
        }) { Text(if(checking)"Checking…" else if(summary==null)"Check caffeine" else "Refresh caffeine") }
    }
}
