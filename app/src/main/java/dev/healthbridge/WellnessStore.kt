package dev.healthbridge

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.time.*
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.json.*

// Only app-private files. Authenticate each logical key so an entry cannot be read under another ID.
internal class WellnessStore(context:Context) {
    private val folder=File(context.noBackupFilesDir,"wellness").apply{mkdirs()}
    private val key:SecretKey by lazy {
        val alias="HealthBridgeWellness"
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        store.getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run{
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }
    private fun file(id:String)=AtomicFile(File(folder,fingerprint(id)))
    @Synchronized fun get(id:String):JsonObject? {
        val file=file(id)
        if(!file.baseFile.exists())return null
        val data=file.readFully()
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,data,0,12))
        cipher.updateAAD(id.toByteArray())
        return Json.parseToJsonElement(String(cipher.doFinal(data,12,data.size-12),Charsets.UTF_8)).jsonObject
    }
    private fun put(id:String,data:JsonObject,authorize:()->Unit) {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key)
        cipher.updateAAD(id.toByteArray())
        check(cipher.iv.size==12)
        val bytes=cipher.iv+cipher.doFinal(data.toString().toByteArray())
        val file=file(id)
        // Reports cannot consume the space reserved for confirmed observations.
        if(id=="logs") {
            if(bytes.size>4_000_000)throw BridgeFailure("STORAGE_LIMIT","Log storage is full. No entry saved.")
        } else if (id == forecastKey || id == learningKey || id == "bed-plan") {
            if (bytes.size > 4_000_000) throw BridgeFailure("STORAGE_LIMIT","Forecast storage is full.")
        } else {
            val reserved=listOf("logs",forecastKey,learningKey,"bed-plan").map{file(it).baseFile}
            val used=(folder.listFiles()?:error("Storage unavailable")).filter{it !in reserved}.sumOf{it.length()}
            if(used-file.baseFile.length()+bytes.size>60_000_000)
                throw BridgeFailure("STORAGE_LIMIT","Report storage is full. You can still request a snapshot.")
        }
        authorize()
        val out=file.startWrite()
        try {
            out.write(bytes)
            authorize()
            file.finishWrite(out)
        } catch(e:Exception){file.failWrite(out);throw e}
        if(get(id)!=data)throw BridgeFailure("STORAGE_ERROR","Unable to confirm the saved entry.")
    }
    @Synchronized fun cache(snapshot:JsonObject,report:JsonObject,authorize:()->Unit) {
        val id=report.str("reportId")!!
        if(get(id)==null)put(id,buildJsonObject{put("snapshot",snapshot);put("report",report)},authorize)
    }
    @Synchronized fun saveForecastData(id:String,data:JsonObject) {
        require(id == forecastKey || id == learningKey || id == "bed-plan")
        put(id,data){}
    }
    fun logs()=get("logs") ?: JsonObject(emptyMap())
    @Synchronized fun log(q:Command.Wellness,authorize:()->Unit):JsonObject {
        val logs=get("logs")?:JsonObject(emptyMap())
        val (next,receipt)=applyEntry(logs,q.copy(at=Instant.now()))
        if(logs!=next)put("logs",next,authorize)
        return receipt
    }
}

internal fun Command.Wellness.details():String=when(tool) {
    "save_beverage_profile" -> buildString {
        append("Save beverage · ").append(args.str("name")).append("\n")
        append(args.str("mg")).append(" mg")
        if(args.str("estimated")!="false")append(" (estimated)")
        args.str("serving_ml")?.let{append(" per $it ml")}
        args.str("recipe")?.let{append("\n$it")}
        append("\nReplaces a matching name for future logs only.")
    }
    "log_caffeine_free_day" -> if(args.str("clear")=="true")"Remove caffeine-free confirmation · $last"
        else if(last==at.atZone(zone).toLocalDate())"No caffeine so far · $last\nConfirm again after today to include the full day."
        else "Confirm no caffeine · $last"
    "log_caffeine_event" -> "Caffeine · "+args.str("mg")+" mg\n"+args.str("time")
    "log_workout_rpe" -> "Workout effort · "+args.str("rpe")+" / 10\n"+args.str("start")+"\nReplaces any rating for this workout."
    else -> "Check-in · $last\n"+args.filterKeys{it!="date"}.entries.joinToString("\n"){
        it.key.replace('_',' ')+"  "+it.value+(if(it.key=="daylight_minutes")" min" else " / 5")
    }+"\nUpdates these fields only."
}

internal fun observation(logs:JsonObject,id:String,at:Instant):JsonObject? =
    logs.objects(id).lastOrNull{Instant.parse(it.str("recordedAt"))<=at}?.get("entry") as? JsonObject

internal fun beverageProfiles(logs:JsonObject):List<JsonObject> =
    logs.keys.filter{it.startsWith("beverage/")}.sorted().mapNotNull{observation(logs,it,Instant.MAX)}

internal fun caffeineFreeDates(logs:JsonObject,q:Command.Wellness,includeProvisional:Boolean=true):List<String> =
    logs.keys.filter{it.startsWith("free/")}.mapNotNull{observation(logs,it,q.at)}
        .filter{it.str("caffeineFree")=="true" &&
            (it.str("provisional")!="true" || includeProvisional && it.str("date")==q.at.atZone(q.zone).toLocalDate().toString())}
        .mapNotNull{it.str("date")}
        .filter{LocalDate.parse(it) in q.first.minusDays(1)..q.last}.sorted()

internal fun applyEntry(logs:JsonObject,q:Command.Wellness):Pair<JsonObject,JsonObject> {
    val entry:JsonObject
    val id:String
    when(q.tool) {
        "save_beverage_profile" -> {
            val name=q.args.str("name")!!.trim().replace(Regex("\\s+")," ")
            id="beverage/"+name.lowercase(java.util.Locale.ROOT)
            if(id !in logs && logs.keys.count{it.startsWith("beverage/")}>=100)
                throw BridgeFailure("PROFILE_LIMIT","Update an existing beverage. The limit is 100 profiles.")
            entry=buildJsonObject {
                put("name",name);put("mg",q.args.num("mg")!!);put("estimated",q.args.str("estimated")!="false")
                q.args.num("serving_ml")?.let{put("serving_ml",it)}
                q.args.str("recipe")?.let{put("recipe",it.trim())}
            }
        }
        "log_caffeine_free_day" -> {
            id="free/"+q.last
            entry=buildJsonObject {
                put("date",q.last.toString());put("caffeineFree",q.args.str("clear")!="true")
                put("provisional",q.args.str("clear")!="true" && q.last==q.at.atZone(q.zone).toLocalDate())
            }
        }
        "log_caffeine_event" -> {
            val at=OffsetDateTime.parse(q.args.str("time")).toInstant().toString()
            val mg=q.args.num("mg")!!
            id="dose/$at/$mg"
            entry=buildJsonObject{put("time",at);put("mg",mg);put("source","HealthBridge")}
        }
        "log_workout_rpe" -> {
            val start=OffsetDateTime.parse(q.args.str("start")).toInstant().toString()
            id="rpe/$start"
            entry=buildJsonObject{put("start",start);put("rpe",q.args.num("rpe"))}
        }
        "log_daily_check_in" -> {
            id="day/"+q.last
            entry=JsonObject(observation(logs,id,q.at).orEmpty()+q.args)
        }
        else -> error("Unsupported entry")
    }
    val dose=q.tool=="log_caffeine_event"
    val unchanged=if(dose)logs[id]==entry else observation(logs,id,q.at)==entry
    val next=when {
        unchanged -> logs
        dose -> JsonObject(logs+(id to entry))
        else -> {
            val revision=buildJsonObject{put("recordedAt",q.at.toString());put("entry",entry)}
            JsonObject(logs+(id to JsonArray(logs.objects(id)+revision)))
        }
    }
    return next to buildJsonObject {
        if(q.tool=="save_beverage_profile")put("profile",entry)
        if(q.tool=="log_caffeine_free_day")entry.forEach{(key,value)->put(key,value)}
        put("entry",entry);put("saved",true);put("unchanged",unchanged)
        put("source","HealthBridge");put("savedTo","Encrypted phone storage")
    }
}
