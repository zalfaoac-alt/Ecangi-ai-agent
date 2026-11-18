package org.ecangi.agent.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.sqlite.db.SupportSQLiteOpenHelper
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * SQLCipher passphrases are random, per-database, and wrapped by an Android Keystore
 * AES-GCM key. A missing/corrupt envelope never falls back to an insecure password.
 * Production requires a clean database or a separate verified plaintext migration.
 */
object IgnacioEncryptedRoom {
    private val lock = Any()

    fun isRobolectric(): Boolean =
        Build.FINGERPRINT.orEmpty().lowercase().contains("robolectric")

    fun factory(context: Context, scope: String): SupportSQLiteOpenHelper.Factory {
        require(scope.matches(Regex("[a-z_]{3,32}"))) { "Unrecognized database scope" }
        System.loadLibrary("sqlcipher")
        return SupportOpenHelperFactory(passphrase(context, scope))
    }

    private fun passphrase(context: Context, scope: String): ByteArray = synchronized(lock) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("ignacio_sqlcipher_" + scope, Context.MODE_PRIVATE)
        val key = wrappingKey("ignacio_sqlcipher_wrap_" + scope)
        val existing = prefs.getString("wrapped_passphrase_v1", null)
        if (existing != null) {
            val envelope = Base64.decode(existing, Base64.NO_WRAP)
            require(envelope.size > 28) { "Encrypted key envelope corrupted" }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, envelope.copyOfRange(0, 12)))
            val unwrapped = cipher.doFinal(envelope.copyOfRange(12, envelope.size))
            check(unwrapped.size == 32) { "Invalid SQLCipher key length" }
            return@synchronized unwrapped
        }
        val random = ByteArray(32)
        SecureRandom().nextBytes(random)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val envelope = cipher.iv + cipher.doFinal(random)
        check(prefs.edit().putString("wrapped_passphrase_v1",
            Base64.encodeToString(envelope, Base64.NO_WRAP)).commit()) {
            "Unable to persist encrypted database key"
        }
        random
    }

    private fun wrappingKey(alias: String): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        val old = ks.getKey(alias, null) as? SecretKey
        if (old != null) return old
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build())
        return generator.generateKey()
    }
}
