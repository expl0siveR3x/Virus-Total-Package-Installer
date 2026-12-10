package com.vtinstaller.app.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Settings live in a private SharedPreferences file. The API key is encrypted
 * with an Android Keystore key so a backup or a curious file browser can't read it.
 */
object Prefs {
    private const val FILE = "vt_settings"

    const val METHOD_AUTO = "auto"
    const val METHOD_SYSTEM = "system"
    const val METHOD_SHIZUKU = "shizuku"
    const val METHOD_ROOT = "root"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun apiKey(ctx: Context): String {
        val stored = sp(ctx).getString("api_key", null) ?: return ""
        if (stored.isEmpty()) return ""
        return runCatching { KeyCrypto.decrypt(stored) }.getOrDefault("")
    }

    fun setApiKey(ctx: Context, key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) {
            sp(ctx).edit().remove("api_key").apply()
        } else {
            val value = runCatching { KeyCrypto.encrypt(trimmed) }.getOrElse { "plain:$trimmed" }
            sp(ctx).edit().putString("api_key", value).apply()
        }
    }

    fun autoUpload(ctx: Context): Boolean = sp(ctx).getBoolean("auto_upload", false)
    fun setAutoUpload(ctx: Context, value: Boolean) = sp(ctx).edit().putBoolean("auto_upload", value).apply()

    fun autoInstallWhenClean(ctx: Context): Boolean = sp(ctx).getBoolean("auto_install_clean", false)
    fun setAutoInstallWhenClean(ctx: Context, value: Boolean) =
        sp(ctx).edit().putBoolean("auto_install_clean", value).apply()

    fun installMethod(ctx: Context): String =
        sp(ctx).getString("install_method", METHOD_AUTO) ?: METHOD_AUTO
    fun setInstallMethod(ctx: Context, value: String) = sp(ctx).edit().putString("install_method", value).apply()

    fun lastTestOk(ctx: Context): Boolean = sp(ctx).getBoolean("key_ok", false)
    fun setLastTestOk(ctx: Context, value: Boolean) = sp(ctx).edit().putBoolean("key_ok", value).apply()

    fun clearAll(ctx: Context) = sp(ctx).edit().clear().apply()
}

private object KeyCrypto {
    private const val ALIAS = "vt_installer_api_key"
    private const val TRANSFORM = "AES/GCM/NoPadding"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val body = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + "." +
            Base64.encodeToString(body, Base64.NO_WRAP)
    }

    fun decrypt(stored: String): String {
        if (stored.startsWith("plain:")) return stored.removePrefix("plain:")
        val parts = stored.split(".")
        if (parts.size != 2) error("bad payload")
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val body = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(body), Charsets.UTF_8)
    }
}

data class Settings(
    val apiKey: String = "",
    val autoUpload: Boolean = false,
    val autoInstallWhenClean: Boolean = false,
    val installMethod: String = Prefs.METHOD_AUTO,
) {
    companion object {
        fun load(ctx: Context) = Settings(
            apiKey = Prefs.apiKey(ctx),
            autoUpload = Prefs.autoUpload(ctx),
            autoInstallWhenClean = Prefs.autoInstallWhenClean(ctx),
            installMethod = Prefs.installMethod(ctx),
        )
    }

    fun save(ctx: Context) {
        Prefs.setApiKey(ctx, apiKey)
        Prefs.setAutoUpload(ctx, autoUpload)
        Prefs.setAutoInstallWhenClean(ctx, autoInstallWhenClean)
        Prefs.setInstallMethod(ctx, installMethod)
    }
}
