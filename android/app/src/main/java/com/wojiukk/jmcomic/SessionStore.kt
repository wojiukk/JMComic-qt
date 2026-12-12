package com.wojiukk.jmcomic

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class LoginSession(
    val username: String = "",
    val token: String = "",
    val cookies: List<String> = emptyList()
) {
    val isLoggedIn: Boolean
        get() = token.isNotBlank()
}

class SessionStore(context: Context) {
    private val preferences =
        context.applicationContext.getSharedPreferences("jm_session", Context.MODE_PRIVATE)

    @Synchronized
    fun load(): LoginSession {
        val encrypted = preferences.getString("session", null) ?: return LoginSession()
        val ivValue = preferences.getString("iv", null) ?: return LoginSession()
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                GCMParameterSpec(128, Base64.decode(ivValue, Base64.NO_WRAP))
            )
            val plain = cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP))
            val json = JSONObject(String(plain, Charsets.UTF_8))
            val cookies = json.optJSONArray("cookies") ?: JSONArray()
            LoginSession(
                username = json.optString("username"),
                token = json.optString("token"),
                cookies = (0 until cookies.length()).mapNotNull { cookies.optString(it) }
            )
        } catch (_: Exception) {
            clear()
            LoginSession()
        }
    }

    @Synchronized
    fun save(session: LoginSession) {
        val cookies = JSONArray()
        session.cookies.forEach { cookies.put(it) }
        val payload = JSONObject()
            .put("username", session.username)
            .put("token", session.token)
            .put("cookies", cookies)
            .toString()
            .toByteArray(Charsets.UTF_8)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(payload)
        preferences.edit()
            .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("session", Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .apply()
    }

    @Synchronized
    fun updateCookies(cookies: List<String>) {
        val current = load()
        save(current.copy(cookies = cookies))
    }

    @Synchronized
    fun clear() {
        preferences.edit().clear().apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "jmcomic_android_session"
    }
}
