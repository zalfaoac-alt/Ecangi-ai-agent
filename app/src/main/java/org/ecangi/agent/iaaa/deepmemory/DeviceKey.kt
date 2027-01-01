package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * The phone's own memory key, created once inside Android Keystore (hardware-backed where the phone has it) and
 * never exported. A marker file records that it was created: if the key is ever missing afterwards (credentials
 * wiped, files copied to another phone) a new key is NOT made silently — memory stays untouched and the owner is
 * told to restore from his passphrase backup ([lost]). Off a phone (unit tests) there is no key: plain JSON.
 */
object DeviceKey {
    @Volatile private var cached: SecretKey? = null
    @Volatile private var marker: File? = null
    /** Unit tests may supply a software key to exercise the encrypted path. */
    @Volatile var override: (() -> SecretKey?)? = null
    /** Android Keystore, or in tests one that can lose its key and refuse to make a new one. */
    @Volatile internal var safe: KeySafe = AndroidKeySafe
    /** True when the key existed once and is gone now: nothing sealed can be opened or overwritten. */
    @Volatile var lost = false
        private set

    fun init(context: Context) = init(context.applicationContext.filesDir)
    /** On the phone (also used by tests to act as the phone): from now on nothing is ever written in plain text. */
    fun init(filesDir: File) { if (marker == null) marker = File(filesDir, "eagle_key_v1.created") }
    /** For tests only: back to "off the phone". */
    internal fun resetForTests() { marker = null; cached = null; lost = false; safe = AndroidKeySafe }

    /** True on the phone (initialised): storage fails closed — no key, no write. Off a phone (unit tests): plain JSON. */
    val onPhone get() = marker != null

    @Synchronized fun get(): SecretKey? {
        override?.let { return it() }
        cached?.let { return it }
        val found = safe.look() ?: return null
        found.key?.let { k ->
            marker?.let { m -> if (!m.exists()) runCatching { m.parentFile?.mkdirs(); m.writeText("1") } }   // remembered from now on
            cached = k; lost = false; return k
        }
        val m = marker ?: return null                     // not initialised with a context: never create blindly
        if (m.exists()) { lost = true; return null }       // it existed before: do not replace it silently
        return runCatching { safe.create().also { m.parentFile?.mkdirs(); m.writeText("1"); cached = it } }.getOrNull()
    }

    /**
     * Only from the owner's restore: the old key is gone for good, so unreadable sealed files are moved aside
     * (".lost-key-…", never deleted) and a new key is made for the restored memory.
     */
    @Synchronized fun startOverAfterLoss(sealedFiles: List<File>) {
        val now = System.currentTimeMillis()
        // Each store and its companions (.prev, .tmp, AtomicFile's .bak) are set aside together, never deleted.
        sealedFiles.flatMap { f -> listOf(f, File(f.path + ".prev"), File(f.path + ".tmp"), File(f.path + ".bak")) }
            .filter { it.exists() }.forEach { SecureJson.moveAside(it, ".lost-key-$now") }
        val m = marker
        check(m == null || !m.exists() || m.delete()) { "the lost key's mark could not be removed" }
        lost = false; cached = null
    }
}

/** Where the memory key lives. */
internal interface KeySafe {
    /** [key] null = the safe answers and holds no usable memory key. */
    class Found(val key: SecretKey?)

    /** null = the safe itself does not answer now; that is never taken for a lost key. */
    fun look(): Found?
    fun create(): SecretKey
}

private object AndroidKeySafe : KeySafe {
    private const val ALIAS = "eagle_memory_v1"
    private const val KEY_BITS = 256

    override fun look(): KeySafe.Found? {
        val store = runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }.getOrNull()
        return store?.let { ks -> KeySafe.Found(runCatching { ks.getKey(ALIAS, null) as? SecretKey }.getOrNull()) }
    }

    override fun create(): SecretKey = KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
        init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_BITS).build())
    }.generateKey()
}
