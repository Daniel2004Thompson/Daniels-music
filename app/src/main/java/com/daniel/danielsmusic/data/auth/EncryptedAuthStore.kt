package com.daniel.danielsmusic.data.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Persists the Better Auth session cookies and cached user in Android Keystore backed
 * AES/GCM encrypted storage. No token or cookie value is ever written as plaintext.
 */
class EncryptedAuthStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun load(): StoredAuthSession? {
        val encoded = prefs.getString(KEY_SESSION, null) ?: return null
        return try {
            val payload = decrypt(encoded)
            parseSession(JSONObject(payload))
        } catch (e: Exception) {
            prefs.edit().remove(KEY_SESSION).apply()
            null
        }
    }

    @Synchronized
    fun save(session: StoredAuthSession) {
        try {
            val payload = encodeSession(session).toString()
            val encrypted = encrypt(payload)
            prefs.edit().putString(KEY_SESSION, encrypted).commit()
        } catch (e: Exception) {
            // If the Keystore entry was invalidated, drop the unreadable session rather
            // than crashing or falling back to plaintext storage.
            prefs.edit().remove(KEY_SESSION).apply()
        }
    }

    @Synchronized
    fun clear() {
        prefs.edit().remove(KEY_SESSION).commit()
    }

    private fun encodeSession(session: StoredAuthSession): JSONObject {
        val user = JSONObject()
            .put("id", session.user.id)
            .put("name", session.user.name)
            .put("email", session.user.email)
            .put("emailVerified", session.user.emailVerified)
        val cookies = JSONObject()
        session.cookies.forEach { (name, value) -> cookies.put(name, value) }
        return JSONObject()
            .put("user", user)
            .put("cookies", cookies)
    }

    private fun parseSession(root: JSONObject): StoredAuthSession? {
        val userObject = root.optJSONObject("user") ?: return null
        val id = userObject.optString("id").trim()
        val email = userObject.optString("email").trim()
        if (id.isEmpty() || email.isEmpty()) return null
        val cookiesObject = root.optJSONObject("cookies") ?: JSONObject()
        val cookies = LinkedHashMap<String, String>()
        val keys = cookiesObject.keys()
        while (keys.hasNext()) {
            val name = keys.next()
            if (name.isBlank()) continue
            val value = cookiesObject.optString(name)
            if (value.isNotEmpty()) cookies[name] = value
        }
        return StoredAuthSession(
            user = AuthUser(
                id = id,
                name = userObject.optString("name").trim(),
                email = email,
                emailVerified = userObject.optBoolean("emailVerified", false),
            ),
            cookies = cookies,
        )
    }

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + encrypted.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        if (combined.size < 2) throw IllegalArgumentException("Invalid stored session")
        val ivLength = combined[0].toInt() and 0xFF
        if (ivLength <= 0 || combined.size <= 1 + ivLength) {
            throw IllegalArgumentException("Invalid stored session")
        }
        val iv = combined.copyOfRange(1, 1 + ivLength)
        val encrypted = combined.copyOfRange(1 + ivLength, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
        val decrypted = cipher.doFinal(encrypted)
        return String(decrypted, Charsets.UTF_8)
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE,
        )
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private companion object {
        const val PREFS_NAME = "daniels_music_auth_secure"
        const val KEY_SESSION = "encrypted_auth_session_v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "daniels_music_auth_key_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
    }
}
