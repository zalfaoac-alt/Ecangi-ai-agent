package org.ecangi.agent

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class GroqKeyStore(context: Context, provider: String = "groq") {
    init { require(provider == "groq" || provider == "gemini") }
    private val file = File(context.noBackupFilesDir, "$provider-key.enc")
    private val alias = "ignacio-$provider-key-v1"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return generator.generateKey()
    }

    @Synchronized fun read(): String {
        if (!file.exists()) return ""
        val data = Base64.decode(file.readText(), Base64.NO_WRAP)
        require(data.size > 12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data.copyOfRange(0, 12)))
        return String(cipher.doFinal(data.copyOfRange(12, data.size)), Charsets.UTF_8)
    }

    @Synchronized fun save(value: String) {
        if (value.isBlank()) { clear(); return }
        require(value.length <= 512)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(Base64.encodeToString(data, Base64.NO_WRAP))
        check(tmp.renameTo(file))
        UnifiedStateMachine.requireVerifiedWrite(value, read(), "encrypted Groq key")
    }

    @Synchronized fun clear() {
        check(!file.exists() || file.delete())
        check(read().isEmpty()) { "READ_AFTER_WRITE_FAILED: key removal" }
    }
}
