package dev.healthbridge

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.platform.LocalDensity
import kotlinx.serialization.json.*

internal val pageColor @Composable get() = MaterialTheme.colorScheme.background
internal val ink @Composable get() = MaterialTheme.colorScheme.onSurface
internal val slate @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
internal val accent @Composable get() = MaterialTheme.colorScheme.primary
internal val mist @Composable get() = MaterialTheme.colorScheme.outlineVariant

@Composable internal fun OneTheme(content:@Composable ()->Unit) {
    val colors=if(isSystemInDarkTheme()) darkColorScheme(
        background=Color.Black,surface=Color(0xFF17171A),surfaceContainerHigh=Color(0xFF262629),
        primary=Color(0xFF83AEFF),onPrimary=Color.Black,onSurface=Color(0xFFF6F6F8),onBackground=Color.White,
        onSurfaceVariant=Color(0xFFB8B8BF),outlineVariant=Color(0xFF37373B),outline=Color(0xFF63636A))
    else lightColorScheme(background=Color(0xFFF2F2F6),surface=Color.White,surfaceContainerHigh=Color.White,
        primary=Color(0xFF135ECB),onPrimary=Color.White,onSurface=Color(0xFF08080A),onBackground=Color(0xFF08080A),
        onSurfaceVariant=Color(0xFF606066),outlineVariant=Color(0xFFE4E4E9),outline=Color(0xFFD2D2DA))
    MaterialTheme(colorScheme=colors,shapes=Shapes(extraLarge=RoundedCornerShape(28.dp)),content=content)
}

// One UI separates a centered viewing area from the reachable controls below it.
// Scrolling replaces the extended title with a compact app bar.
@Composable internal fun OnePage(title:String, subtitle:String, back:(()->Unit)?=null,
                                 body:@Composable ColumnScope.()->Unit){
    val scroll=rememberScrollState()
    Surface(color=pageColor,modifier=Modifier.fillMaxSize()){
        BoxWithConstraints(Modifier.safeDrawingPadding().fillMaxSize(), contentAlignment=Alignment.TopCenter) {
            val top=(maxHeight*0.29f).coerceIn(138.dp,265.dp)
            val limit=with(LocalDensity.current){(top-55.dp).toPx()}
            val compact by remember(scroll,limit){derivedStateOf {scroll.value>=limit}}
            Column(Modifier.widthIn(max=680.dp).fillMaxSize().verticalScroll(scroll)
                .padding(horizontal=16.dp).padding(bottom=40.dp),horizontalAlignment=Alignment.CenterHorizontally){
                Column(Modifier.fillMaxWidth().heightIn(min=top).padding(vertical=24.dp)
                    .graphicsLayer { alpha=(1f-scroll.value/limit).coerceIn(0f,1f) },
                    horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                    Text(title,fontSize=33.sp,lineHeight=40.sp,fontWeight=FontWeight.Normal,
                        textAlign=TextAlign.Center,modifier=Modifier.semantics{heading()})
                    Text(subtitle,Modifier.padding(top=7.dp),color=slate,fontSize=15.sp,textAlign=TextAlign.Center)
                }
                body()
            }
            if(compact || back!=null){
                Row(Modifier.widthIn(max=680.dp).fillMaxWidth().heightIn(min=55.dp)
                    .background(if(compact)pageColor else Color.Transparent)
                    .padding(horizontal=if(back==null)24.dp else 8.dp),verticalAlignment=Alignment.CenterVertically){
                    if(back!=null)IconButton(onClick=back,modifier=Modifier.semantics{contentDescription="Back"}){
                        val color=ink
                        Canvas(Modifier.size(24.dp)){
                            val line=3.dp.toPx()
                            val x=size.width
                            drawLine(color,androidx.compose.ui.geometry.Offset(.63f*x,.16f*x),androidx.compose.ui.geometry.Offset(.29f*x,.5f*x),line,StrokeCap.Round)
                            drawLine(color,androidx.compose.ui.geometry.Offset(.29f*x,.5f*x),androidx.compose.ui.geometry.Offset(.63f*x,.84f*x),line,StrokeCap.Round)
                        }
                    }
                    if(compact)Text(title,fontWeight=FontWeight.Bold,fontSize=22.sp)
                }
            }
        }
    }
}

@Composable internal fun Panel(title:String, content:@Composable ColumnScope.()->Unit){
    if(title.isNotEmpty())Text(title,color=slate,fontSize=14.sp,fontWeight=FontWeight.Medium,
        modifier=Modifier.fillMaxWidth().padding(start=20.dp,top=22.dp,bottom=7.dp).semantics{heading()})
    Surface(shape=RoundedCornerShape(25.dp),color=MaterialTheme.colorScheme.surface,contentColor=ink){
        Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=9.dp),content=content)
    }
}
@Composable internal fun ActionRow(text:String, detail:String?=null, onClick:()->Unit){
    Column(Modifier.fillMaxWidth().heightIn(min=52.dp).clickable(onClick=onClick).padding(vertical=10.dp),
        verticalArrangement=Arrangement.Center){
        Text(text,fontSize=17.sp,lineHeight=22.sp)
        if(!detail.isNullOrBlank())Text(detail,color=accent,fontSize=14.sp,lineHeight=20.sp)
    }
}
@Composable internal fun OneSwitch(checked:Boolean,onCheckedChange:(Boolean)->Unit,
    modifier:Modifier=Modifier,enabled:Boolean=true,highlight:Boolean=false){
    val offset by animateDpAsState(if(checked)19.dp else 2.dp,label="Toggle position")
    val rail=when{highlight->Color.White; checked->Color(0xFF346CF2);isSystemInDarkTheme()->Color(0xFF66666B);else->Color(0xFF9A9AA0)}
    Box(modifier.size(50.dp,48.dp).alpha(if(enabled)1f else .5f)
        .toggleable(value=checked,enabled=enabled,role=Role.Switch,onValueChange=onCheckedChange),contentAlignment=Alignment.CenterEnd){
        Box(Modifier.size(42.dp,25.dp).background(rail,CircleShape),contentAlignment=Alignment.CenterStart){
            Box(Modifier.offset { IntOffset(offset.roundToPx(),0) }.size(21.dp).background(if(highlight)Color(0xFF346CF2) else Color.White,CircleShape))
        }
    }
}
@Composable internal fun ToolList(back:()->Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val read=definitions.keys.count(::isReadTool)
    OnePage("MCP tools","$read read tools · ${definitions.size-read} actions",back){
        BasicTextField(value=query,onValueChange={query=it},singleLine=true,textStyle=LocalTextStyle.current.copy(color=ink,fontSize=17.sp),
            cursorBrush=SolidColor(accent),modifier=Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface,CircleShape)
                .padding(horizontal=20.dp,vertical=14.dp).semantics{contentDescription="Search tools"},
            decorationBox={edit-> Box { if(query.isEmpty())Text("Search tools",color=slate,fontSize=17.sp);edit() } })
        val results=definitions.values.filter{ it.name.replace('_',' ').contains(query.replace('_',' '),true)||it.description.contains(query,true) }
        if(results.isEmpty()) Text("No matching tools",Modifier.padding(28.dp),color=slate)
        for((name,group) in results.groupBy{if(isReadTool(it.name)) "Read" else "Actions"}.toSortedMap(reverseOrder())){
            Panel("$name (${group.size})"){
                group.sortedBy{it.name}.forEachIndexed { index,tool ->
                    if(index>0) HorizontalDivider(color=mist)
                    val open=selected==tool.name
                    val title=tool.name.removePrefix("get_").replace('_',' ').replaceFirstChar{it.uppercase()}
                    ActionRow(title,if(open) tool.name else null) { selected=if(open)null else tool.name }
                    if(open){
                        Text(tool.description,color=slate,fontSize=15.sp,lineHeight=21.sp)
                        val properties=tool.schema.properties.orEmpty()
                        Text(if(properties.isEmpty())"No inputs" else "Inputs",color=accent,fontSize=14.sp,modifier=Modifier.padding(top=10.dp))
                        for ((key,field) in properties){
                            val hint=field.jsonObject["description"]?.jsonPrimitive?.content
                            Text(key+if(key in tool.schema.required.orEmpty())" · Required" else " · Optional",fontWeight=FontWeight.Medium,fontSize=14.sp)
                            if(hint!=null)Text(hint,color=slate,fontSize=14.sp,lineHeight=18.sp)
                        }
                        Spacer(Modifier.height(14.dp))
                    }
                }
            }
        }
    }
}
