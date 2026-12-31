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
        } else {
            val logs=file("logs").baseFile
            val used=(folder.listFiles()?:error("Storage unavailable")).filter{it!=logs}.sumOf{it.length()}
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
    @Synchronized fun log(q:Command.Wellness,authorize:()->Unit):JsonObject {
        val logs=get("logs")?:JsonObject(emptyMap())
        val (next,receipt)=applyEntry(logs,q.copy(at=Instant.now()))
        if(logs!=next)put("logs",next,authorize)
        return receipt
    }
}

internal fun Command.Wellness.details():String=when(tool) {
    "log_caffeine_event" -> "Caffeine · "+args.str("mg")+" mg\n"+args.str("time")
    "log_workout_rpe" -> "Workout effort · "+args.str("rpe")+" / 10\n"+args.str("start")+"\nReplaces any rating for this workout."
    else -> "Check-in · $last\n"+args.filterKeys{it!="date"}.entries.joinToString("\n"){
        it.key.replace('_',' ')+"  "+it.value+(if(it.key=="daylight_minutes")" min" else " / 5")
    }+"\nUpdates these fields only."
}

internal fun observation(logs:JsonObject,id:String,at:Instant):JsonObject? =
    logs.objects(id).lastOrNull{Instant.parse(it.str("recordedAt"))<=at}?.get("entry") as? JsonObject

internal fun applyEntry(logs:JsonObject,q:Command.Wellness):Pair<JsonObject,JsonObject> {
    val entry:JsonObject
    val id:String
    when(q.tool) {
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
        put("entry",entry);put("saved",true);put("unchanged",unchanged)
        put("source","HealthBridge");put("savedTo","Encrypted phone storage")
    }
}
