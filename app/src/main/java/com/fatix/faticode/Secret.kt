package com.fatix.faticode

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** GitHub token encrypted with a key that never leaves the Android Keystore. */
object Secret {
    private const val ALIAS = "faticode_github"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, purposes)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("github", Context.MODE_PRIVATE)

    fun save(c: Context, token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = cipher.iv + cipher.doFinal(token.encodeToByteArray())
        prefs(c).edit().putString("token", Base64.encodeToString(data, Base64.NO_WRAP)).apply()
    }

    fun load(c: Context): String? = runCatching {
        val data = Base64.decode(prefs(c).getString("token", null)!!, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        cipher.doFinal(data, 12, data.size - 12).decodeToString()
    }.getOrNull()

    fun clear(c: Context) = prefs(c).edit().remove("token").apply()
}
