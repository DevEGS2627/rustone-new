package com.itsyourap.rustone.jio

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Stores router-issued SIP credentials encrypted with an Android Keystore AES-GCM key. */
class SipCredentialsStore(context: Context) {
    private val prefs = context.getSharedPreferences("rustone-secure", Context.MODE_PRIVATE)
    private val alias = "rustone.jio.sip.credentials.v1"

    fun save(c: JioProvisioningClient.SipCredentials) {
        val json = JSONObject().apply {
            put("router", c.router); put("number", c.number); put("username", c.username)
            put("password", c.password); put("domain", c.homeDomain); put("realm", c.realm); put("instanceUuid", c.instanceUuid)
            put("validity", c.validitySeconds ?: JSONObject.NULL)
        }.toString()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(json.toByteArray(StandardCharsets.UTF_8))
        val blob = ByteArray(cipher.iv.size + encrypted.size)
        System.arraycopy(cipher.iv, 0, blob, 0, cipher.iv.size)
        System.arraycopy(encrypted, 0, blob, cipher.iv.size, encrypted.size)
        prefs.edit().putString("credentials", Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
    }

    fun load(): JioProvisioningClient.SipCredentials? = runCatching {
        val blob = Base64.decode(prefs.getString("credentials", null) ?: return null, Base64.NO_WRAP)
        require(blob.size > 12)
        val iv = blob.copyOfRange(0, 12)
        val data = blob.copyOfRange(12, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        val json = JSONObject(String(cipher.doFinal(data), StandardCharsets.UTF_8))
        JioProvisioningClient.SipCredentials(
            json.getString("router"), json.getString("number"), json.getString("username"),
            json.getString("password"), json.getString("domain"), json.getString("realm"), json.getString("instanceUuid"),
            if (json.isNull("validity")) null else json.getLong("validity")
        )
    }.getOrNull()

    fun clear() { prefs.edit().remove("credentials").apply() }

    private fun key(): SecretKey {
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }
}
