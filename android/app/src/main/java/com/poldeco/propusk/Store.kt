package com.poldeco.propusk

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Логин и пароль шифруются ключом из Android Keystore, который не покидает телефон. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("secure", Context.MODE_PRIVATE)

    fun load(): Pair<String, String>? = get("login")?.let { l -> get("password")?.let { l to it } }
    fun save(login: String, password: String) { put("login", login); put("password", password); signedOut = false }
    /** Данные входа сохранены, но сами не входим: пользователь вышел или пароль не подошёл. */
    var signedOut: Boolean
        get() = prefs.getBoolean("out", false)
        set(v) = prefs.edit().putBoolean("out", v).apply()
    /** Номер запуска: дневные фото заставки чередуются. */
    fun nextLaunch(): Int = prefs.getInt("launch", 0).also { prefs.edit().putInt("launch", (it + 1) % 1000).apply() }

    var visitorName: String
        get() = get("name").orEmpty()
        set(v) = put("name", v)
    fun forget() = prefs.edit().remove("login").remove("password").remove("out").apply()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            generateKey()
        }
    }

    private fun get(name: String): String? = prefs.getString(name, null)?.let {
        runCatching {
            val raw = Base64.decode(it, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
            String(c.doFinal(raw, 12, raw.size - 12))
        }.getOrNull()
    }

    private fun put(name: String, value: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        prefs.edit().putString(name, Base64.encodeToString(c.iv + c.doFinal(value.toByteArray()), Base64.NO_WRAP)).apply()
    }

    private companion object { const val ALIAS = "propusk" }
}
