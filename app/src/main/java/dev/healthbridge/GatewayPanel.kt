package dev.healthbridge

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun GatewayPanel(remote: RemoteAccess, online: Boolean, copy: (String,Boolean) -> Unit,openTools:()->Unit) {
    val link by remote.link.collectAsStateWithLifecycle()
    val enabled by remote.enabled.collectAsStateWithLifecycle()
    val agents by remote.agents.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<String?>(null) }
    var showId by remember { mutableStateOf(false) }
    var manage by remember { mutableStateOf(false) }

    if (remote.endpoint.isEmpty()) {
        Text("Local access only", fontWeight=FontWeight.Medium)
        Text("To use a gateway, configure the address before you build the app.",fontSize=14.sp)
        HorizontalDivider(color=mist)
        ActionRow("MCP tools","${definitions.size} tools",openTools)
        return
    }

    Row(verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Encrypted tunnel",fontWeight=FontWeight.Medium)
            val label = if (!enabled) "Off" else if (!online) "Start the server to connect" else link
            Text(label, color=MaterialTheme.colorScheme.primary, fontSize=14.sp)
        }
        OneSwitch(checked=enabled,onCheckedChange=remote::setEnabled,
            modifier=Modifier.semantics { contentDescription="Enable encrypted tunnel" })
    }
    HorizontalDivider(color=mist)
    ActionRow("Manage agents","${agents.size} active") {manage=true}
    HorizontalDivider(color=mist)
    val readCount=definitions.keys.count(::isReadTool)
    ActionRow("MCP tools","$readCount read tools · ${definitions.size-readCount} actions",openTools)
    HorizontalDivider(color=mist)
    var connection by remember {mutableStateOf(false)}
    ActionRow("Connection details",if(connection)null else "Gateway URL and pairing ID") {connection=!connection}
    if(connection){
        Text(remote.endpoint+"/mcp",fontSize=14.sp,color=slate,lineHeight=20.sp)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            TextButton(onClick={ copy(remote.endpoint+"/mcp",false) }) { Text("Copy URL") }
            TextButton(onClick={showId=true}) { Text("Pairing ID") }
        }
    }

    if (showId) {
        val id = remember { fingerprint(remote.deviceKey) }
        AlertDialog(modifier=Modifier.padding(bottom=6.dp),onDismissRequest={showId=false},title={ Text("Pair this phone") },text={
            Column {
                Text("Use this device fingerprint for the gateway configuration. It cannot authorize an AI client.")
                Spacer(Modifier.height(12.dp))
                Text(id,fontFamily=FontFamily.Monospace,fontSize=14.sp,lineHeight=21.sp)
            }
        },confirmButton={TextButton(onClick={showId=false}) { Text("Done") }},
            dismissButton={TextButton(onClick={copy(id,false)}) { Text("Copy ID") }})
    }
    if (manage) {
        AlertDialog(modifier=Modifier.padding(bottom=6.dp),onDismissRequest={manage=false},title={Text("Agent access")},text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Choose a client. Only share a key with its intended app.",fontSize=14.sp)
                Spacer(Modifier.height(12.dp))
                for(name in agentNames) {
                    val agent = agents.firstOrNull { it.name==name }
                    TextButton(onClick={manage=false; selected=name},modifier=Modifier.fillMaxWidth()) {
                        Text(name, modifier=Modifier.weight(1f))
                        Text(when(agent?.write) { null->"Off";true->"Actions";false->"Read only" },fontSize=12.sp)
                    }
                }
            }
        },confirmButton={TextButton(onClick={manage=false}) { Text("Done") }})
    }
    selected?.let { name ->
        val agent = agents.firstOrNull { it.name==name }
        var confirm by remember(name) { mutableStateOf<String?>(null) }
        var notice by remember(name) { mutableStateOf("") }
        AlertDialog(modifier=Modifier.padding(bottom=6.dp),onDismissRequest={ selected=null },title={Text(name)},text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                if(agent == null) {
                    Text("This client has no access. A new key allows the read tools, subject to phone permissions. Only give it to a client you trust.")
                    Button(onClick={remote.create(name)}) { Text("Create read-only key") }
                } else {
                    Text("Use a bearer key or authorize this agent from its browser sign-in page.",fontSize=14.sp)
                    Button(onClick={copy(agent.key,true);notice="Key copied. Paste it into the client’s credential field."},modifier=Modifier.fillMaxWidth()) {
                        Text("Copy agent key")
                    }
                    OutlinedButton(onClick={copy(remote.codes.issue(agent),true);notice="One-time code copied. Valid for 5 minutes. Paste it only on the HealthBridge sign-in page."},
                        modifier=Modifier.fillMaxWidth(),enabled=enabled && link=="Connected") { Text("Copy OAuth code") }
                    if (notice.isNotBlank()) Text(notice,fontSize=13.sp,color=MaterialTheme.colorScheme.primary)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("Allow meals and log requests",Modifier.weight(1f),fontWeight=FontWeight.Medium)
                        OneSwitch(checked=agent.write,onCheckedChange={remote.setWrite(agent,it)},
                            modifier=Modifier.semantics { contentDescription="Allow meals and log requests" })
                    }
                    Text("When enabled, the client can log meals directly. Deletions and each wellness log require your approval here. Reconnect OAuth clients to request more permissions.",fontSize=13.sp,lineHeight=18.sp)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("Share profile and GPS",Modifier.weight(1f),fontWeight=FontWeight.Medium)
                        OneSwitch(checked=agent.personal,onCheckedChange={remote.setPersonal(agent,it)},
                            modifier=Modifier.semantics { contentDescription="Share profile and GPS" })
                    }
                    Text("Allows this agent to request your profile and exercise routes if granted in Samsung Health.",fontSize=13.sp,lineHeight=18.sp)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("Samsung food history",Modifier.weight(1f),fontWeight=FontWeight.Medium)
                        OneSwitch(checked=agent.samsungFood,onCheckedChange={remote.setFood(agent,it)},
                            modifier=Modifier.semantics { contentDescription="Samsung food history" })
                    }
                    Text("Share Samsung nutrition separately from your Health Connect diary.",fontSize=13.sp,lineHeight=18.sp)
                    Row {
                        TextButton(onClick={confirm="Rotate"}) { Text("Rotate key") }
                        TextButton(onClick={confirm="Revoke"}) { Text("Revoke",color=MaterialTheme.colorScheme.error) }
                    }
                    if(confirm!=null) {
                        Text("Old keys and OAuth grants will stop working.",fontSize=13.sp)
                        TextButton(onClick={
                            if(confirm=="Revoke") remote.revoke(name) else remote.create(name)
                            notice=""
                            confirm=null
                        }) { Text("Confirm $confirm") }
                    }
                }
            }
        },confirmButton={ TextButton(onClick={selected=null;manage=true}) { Text("Back to agents") } })
    }
}

@Composable
internal fun PendingDeletion(gate: DeleteGate) {
    val pending by gate.pending.collectAsStateWithLifecycle()
    pending?.let { item ->
        AlertDialog(modifier=Modifier.padding(bottom=6.dp),onDismissRequest={gate.answer(item,false)},title={Text(if(item.details==null)"Delete meal?" else "Save wellness entry?")},text={
            Column {
                if(item.details!=null) {
                    Text(item.agent+" requests an encrypted entry on this phone.")
                    Text(item.details, fontWeight=FontWeight.Medium)
                } else {
                Text("${item.agent} wants to permanently delete a Health Connect entry. Approve only if you requested this correction.")
                Text("Record ending in " + item.recordId.takeLast(12),fontFamily=FontFamily.Monospace,fontSize=13.sp)
                }
            }
        },confirmButton={TextButton(onClick={gate.answer(item,true)}) { if(item.details==null) Text("Delete meal",color=MaterialTheme.colorScheme.error) else Text("Save") }},
            dismissButton={TextButton(onClick={gate.answer(item,false)}) { Text("Deny") }})
    }
}
