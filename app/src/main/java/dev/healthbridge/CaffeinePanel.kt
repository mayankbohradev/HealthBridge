package dev.healthbridge

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.ZonedDateTime
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

@Composable internal fun CaffeinePanel(app:BridgeApp) {
    val scope=rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf<List<JsonObject>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    Panel("Caffeine") {
        Text("Meal logs include recognised drinks. A saved recipe replaces the standard estimate.",color=slate,fontSize=14.sp,lineHeight=20.sp)
        summary?.let { (window,remaining,quality) ->
            HorizontalDivider(Modifier.padding(vertical=14.dp),color=mist)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Estimated cutoff",color=slate,fontSize=13.sp)
                    Text(window.str("cutoff") ?: "—",fontSize=26.sp,fontWeight=FontWeight.SemiBold)
                    Text("For 100 mg",color=slate,fontSize=13.sp)
                }
                Column(Modifier.weight(1f)) {
                    Text("Remaining",color=slate,fontSize=13.sp)
                    Text(remaining.num("remainingMg")?.let{"$it mg"} ?: "Unknown",fontSize=22.sp,fontWeight=FontWeight.SemiBold)
                    Text("From logged drinks",color=slate,fontSize=13.sp)
                }
            }
            val pairs=quality.num("pairedNights")?.toInt() ?: 0
            val unknown=quality.num("unknownDays")?.toInt() ?: 0
            Text("$pairs paired nights · $unknown unknown days in 28 days",fontSize=14.sp,modifier=Modifier.padding(top=14.dp))
            Text("These estimates cannot establish a safe dose.",color=slate,fontSize=13.sp)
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
                        listOf("get_caffeine_window","get_caffeine_remaining",q.tool).map{caffeineInsights(it,data,args)}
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
