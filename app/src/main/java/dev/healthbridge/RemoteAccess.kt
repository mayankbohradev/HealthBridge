package dev.healthbridge

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow

// Separate, non-exportable encryption key per app install. No keys in the APK or backup.
private class DeviceVault(context: Context) {
    private val prefs = context.getSharedPreferences("gateway-secrets", Context.MODE_PRIVATE)
    private val name = "HealthBridgeRemoteV2"
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey(name,null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(name,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }
    fun get(label: String): String? {
        val stored = prefs.getString(label,null) ?: return null
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,bytes.copyOfRange(0,12)))
        cipher.updateAAD(label.toByteArray())
        return String(cipher.doFinal(bytes,12,bytes.size-12),Charsets.UTF_8)
    }
    fun put(label:String, value:String?) {
        if(value==null) {
            prefs.edit { remove(label) }
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key)
        cipher.updateAAD(label.toByteArray())
        val sealed = Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()),Base64.NO_WRAP)
        prefs.edit { putString(label,sealed) }
    }
}

internal class RemoteAccess(context: Context) {
    private val vault = DeviceVault(context)
    private val prefs = context.getSharedPreferences("gateway",Context.MODE_PRIVATE)
    val endpoint = validateGateway(BuildConfig.GATEWAY).orEmpty()
    val enabled = MutableStateFlow(endpoint.isNotEmpty() && prefs.getBoolean("connected:$endpoint",false))
    val lan = MutableStateFlow(prefs.getBoolean("lan",false))
    val link = MutableStateFlow("Disconnected")
    val codes = LinkCodes()
    val deletion = DeleteGate()
    val deviceKey by lazy {
        vault.get("device:$endpoint") ?: newToken().also { vault.put("device:$endpoint",it) }
    }
    val agents = MutableStateFlow(agentNames.mapNotNull { name ->
        vault.get(name)?.let { Agent(name,it,prefs.getBoolean("write:$name",false), personal=prefs.getBoolean("personal:$name",false), samsungFood=prefs.getBoolean("food:$name",false)) }
    })

    fun setEnabled(value: Boolean) {
        if (value && endpoint.isEmpty()) return
        prefs.edit { putBoolean("connected:$endpoint",value) }
        enabled.value = value
        if (!value) { codes.clear(); deletion.cancelRemote() }
    }
    fun setLan(value:Boolean) {
        prefs.edit { putBoolean("lan",value) }
        lan.value = value
    }
    // New grants and rotations always start with read-only access.
    fun create(name:String) {
        require(name in agentNames)
        val agent=Agent(name,"hb2_"+newToken(),false)
        replace(name,agent)
    }
    fun revoke(name:String) = replace(name,null)
    fun setWrite(agent:Agent,allowed:Boolean) {
        if (agent in agents.value) replace(agent.name,agent.changeWrite(allowed))
    }
    fun setPersonal(agent:Agent,allowed:Boolean) {
        if (agent in agents.value) replace(agent.name,agent.changePersonal(allowed))
    }
    fun setFood(agent:Agent,allowed:Boolean) {
        if (agent in agents.value) replace(agent.name,agent.changeFood(allowed))
    }
    private fun replace(name:String, next:Agent?) {
        codes.clear()
        prefs.edit { putBoolean("write:$name",next?.write==true); putBoolean("personal:$name",next?.personal==true); putBoolean("food:$name",next?.samsungFood==true) }
        vault.put(name,next?.key)
        agents.value = agents.value.filterNot { it.name==name } + listOfNotNull(next)
        deletion.cancelRemote(name)
    }
}
