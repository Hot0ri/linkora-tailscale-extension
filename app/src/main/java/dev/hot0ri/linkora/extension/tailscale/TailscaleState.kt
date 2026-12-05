package dev.hot0ri.linkora.extension.tailscale

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Extension-private state. The auth key is AES-GCM encrypted with an Android Keystore key. */
object TailscaleState {
    private const val PREFS = "tailscale_extension_private"
    const val SOURCE_LINKORA = "linkora"
    const val SOURCE_MANUAL = "manual"
    private const val KEY_ALIAS = "hot0ri_tailscale_auth_key"

    data class Snapshot(
        val status: String = "disconnected",
        val hostname: String = "",
        val url: String = "",
        val projectName: String = "",
        val projectId: String = "",
        val localPort: Int = 0,
        val deviceHostname: String = "linkora-phone",
        val message: String = "",
        val hasAuthKey: Boolean = false,
        val projectSource: String = "",
    )

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun migrateLegacy(context: Context) {
        val p = prefs(context)
        val storedName = p.getString("projectName", "") ?: ""
        val storedSource = p.getString("projectSource", "") ?: ""
        if (storedSource.isBlank() && storedName == "Smoke Project") {
            p.edit()
                .putString("status", "disconnected")
                .putString("hostname", "")
                .putString("url", "")
                .putString("projectName", "")
                .putString("projectId", "")
                .putInt("localPort", 0)
                .putString("projectSource", "")
                .apply()
        }
    }

    fun snapshot(context: Context): Snapshot {
        val p = prefs(context)
        val storedName = p.getString("projectName", "") ?: ""
        val storedSource = p.getString("projectSource", "") ?: ""
        // Legacy smoke/manual defaults were persisted as if they were a real
        // Linkora project. Treat them as no supplied project.
        val legacySmoke = storedSource.isBlank() && storedName == "Smoke Project"
        val storedStatus = p.getString("status", "disconnected") ?: "disconnected"
        return Snapshot(
            status = if (legacySmoke && storedStatus == "exposed") "disconnected" else storedStatus,
            hostname = if (legacySmoke) "" else p.getString("hostname", "") ?: "",
            url = if (legacySmoke) "" else p.getString("url", "") ?: "",
            projectName = if (legacySmoke) "" else storedName,
            projectId = if (legacySmoke) "" else p.getString("projectId", "") ?: "",
            localPort = if (legacySmoke) 0 else p.getInt("localPort", 0),
            deviceHostname = p.getString("deviceHostname", "linkora-phone") ?: "linkora-phone",
            message = p.getString("message", "") ?: "",
            hasAuthKey = !p.getString("authKeyCipher", null).isNullOrBlank(),
            projectSource = if (legacySmoke) "" else storedSource,
        )
    }

    fun saveSelection(
        context: Context,
        projectName: String,
        projectId: String,
        localPort: Int,
        deviceHostname: String,
        source: String = snapshot(context).projectSource,
    ) {
        prefs(context).edit()
            .putString("projectName", projectName.trim())
            .putString("projectId", projectId.trim())
            .putInt("localPort", if (localPort in 1..65535) localPort else 0)
            .putString("projectSource", source)
            .putString("deviceHostname", sanitizeHostname(deviceHostname))
            .apply()
    }

    fun update(context: Context, status: String, hostname: String = snapshot(context).hostname,
               url: String = snapshot(context).url, message: String = "") {
        prefs(context).edit()
            .putString("status", status)
            .putString("hostname", hostname)
            .putString("url", url)
            .putString("message", message.take(500))
            .apply()
    }

    fun saveAuthKey(context: Context, authKey: String) {
        if (authKey.isBlank()) return
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(authKey.trim().toByteArray(Charsets.UTF_8))
        prefs(context).edit()
            .putString("authKeyCipher", Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString("authKeyIv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    fun authKey(context: Context): String {
        val p = prefs(context)
        val encrypted = p.getString("authKeyCipher", null) ?: return ""
        val iv = p.getString("authKeyIv", null) ?: return ""
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    fun clearAuthKey(context: Context) {
        prefs(context).edit().remove("authKeyCipher").remove("authKeyIv").apply()
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    fun sanitizeHostname(value: String): String =
        value.trim().lowercase().replace(Regex("[^a-z0-9-]"), "-").trim('-')
            .ifBlank { "linkora-phone" }.take(63)
}
