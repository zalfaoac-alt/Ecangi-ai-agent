package org.ecangi.agent.iaaa.deepmemory

import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * The phone's own memory key, created inside Android Keystore (hardware-backed where the phone has it) and never
 * exported. Off a phone (unit tests) there is no Keystore and the stores stay plain JSON. A key can be lost if the
 * owner wipes the phone's credentials — that is what the passphrase backup is for.
 */
object DeviceKey {
    private const val ALIAS = "eagle_memory_v1"
    @Volatile private var cached: SecretKey? = null
    /** Unit tests may supply a software key to exercise the encrypted path. */
    @Volatile var override: (() -> SecretKey?)? = null

    fun get(): SecretKey? = override?.invoke() ?: cached ?: runCatching {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(android.security.keystore.KeyGenParameterSpec.Builder(ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }.getOrNull()?.also { cached = it }
}
