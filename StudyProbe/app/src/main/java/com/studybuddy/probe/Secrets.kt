package com.studybuddy.probe

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Claude API 키를 Android Keystore로 암호화해 앱 내부 저장소에만 보관한다. */
object Secrets {
    private const val ALIAS = "studyprobe_api_key"
    private const val PREF = "secrets"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    // Claude 키는 예전 이름(iv/key) 그대로, 다른 서비스 키는 이름을 붙여 보관
    private fun names(name: String) = if (name == "claude") "iv" to "key" else "iv_$name" to "key_$name"

    fun saveApiKey(ctx: Context, value: String) = saveKey(ctx, "claude", value)
    fun apiKey(ctx: Context): String? = key(ctx, "claude")

    fun saveKey(ctx: Context, name: String, value: String) {
        val (ivName, keyName) = names(name)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val enc = c.doFinal(value.trim().toByteArray())
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(ivName, Base64.encodeToString(c.iv, Base64.NO_WRAP))
            .putString(keyName, Base64.encodeToString(enc, Base64.NO_WRAP))
            .apply()
    }

    fun key(ctx: Context, name: String): String? {
        val (ivName, keyName) = names(name)
        val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val iv = p.getString(ivName, null) ?: return null
        val enc = p.getString(keyName, null) ?: return null
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(c.doFinal(Base64.decode(enc, Base64.NO_WRAP)))
        } catch (_: Exception) { null }
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
