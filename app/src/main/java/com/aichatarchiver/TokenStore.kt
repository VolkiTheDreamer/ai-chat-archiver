package com.aichatarchiver

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class TokenStore(context: Context) {
    private val preferences = context.getSharedPreferences("github", Context.MODE_PRIVATE)

    fun repository(): String = preferences.getString("repository", "").orEmpty()
    fun hasToken(): Boolean = preferences.contains("token")

    fun save(repository: String, replacementToken: String) {
        val editor = preferences.edit().putString("repository", repository.trim())
        if (replacementToken.isNotBlank()) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
            val encrypted = cipher.doFinal(replacementToken.trim().toByteArray(Charsets.UTF_8))
            val encoder = Base64.getEncoder()
            editor.putString("token", encoder.encodeToString(cipher.iv) + "." + encoder.encodeToString(encrypted))
        }
        check(editor.commit())
    }

    fun token(): String? {
        val stored = preferences.getString("token", null) ?: return null
        val (iv, encrypted) = stored.split('.', limit = 2)
        val decoder = Base64.getDecoder()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, decoder.decode(iv)))
        return String(cipher.doFinal(decoder.decode(encrypted)), Charsets.UTF_8)
    }

    fun clear() {
        check(preferences.edit().remove("token").commit())
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS)
    }

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create)
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build())
        return generator.generateKey()
    }

    private companion object { const val ALIAS = "ai_chat_archiver_github_v1" }
}
