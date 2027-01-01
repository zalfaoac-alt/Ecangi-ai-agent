package org.ecangi.agent

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** What the phone says about the key that opens the credentials. */
internal enum class PhoneKey {
    PRESENT,
    /** Proven: the phone's key store works and does not hold it. */
    GONE,
    /** Not listed, but the key store could not prove that it works. */
    DOUBTFUL,
    /** The key store gave no answer. */
    SILENT
}

/** The phone's part of the sealed credentials. */
internal interface KeyVaultPhone {
    /** Opens the file, or throws. Creates the phone's key when there is none. */
    fun open(name: String): SharedPreferences
    fun holdsCredentials(name: String): Boolean
    fun key(): PhoneKey
    /** The key seals and opens a value of its own. */
    fun keyWorks(): Boolean
    /** Keeps a verified copy of the sealed file, then removes the file. False: nothing was removed. */
    fun setAside(name: String): Boolean
    fun pause()
}

/**
 * One sealed file of credentials, shared by several stores. A file that does not open is never deleted: the next use
 * tries again. Only when the owner enters a key anew, and the file is proven unreadable for good, is it set aside.
 */
internal class SealedKeyVault(private val phone: KeyVaultPhone, private val name: String,
                              /** For the phone's log: never a key or a part of one. */
                              private val note: (String) -> Unit = { Log.e("IgnacioKeyStore", it) }) {
    private var opened: SharedPreferences? = null
    private var epoch = -1
    private var lastFailure: Exception? = null

    /** Null: it does not open now. That says nothing about which keys it holds. */
    fun reading(): SharedPreferences? = synchronized(LOCK) {
        if (epoch != replaced) opened = null
        opened ?: tryOpen()
    }

    /** For a key the owner has just entered. */
    fun writing(mayReplace: Boolean): SharedPreferences? = synchronized(LOCK) {
        var found = reading()
        var mismatch = sealedWithAnotherKey()
        repeat(RETRIES) {
            if (found == null) { phone.pause(); found = tryOpen(); mismatch = mismatch && sealedWithAnotherKey() }
        }
        found ?: if (mayReplace && unreadableForGood(mismatch) && phone.setAside(name)) {
            replaced++
            note("Sealed credentials were unreadable and set aside; none was deleted")
            tryOpen()
        } else null
    }

    private fun tryOpen(): SharedPreferences? {
        // Opening creates a new phone key when the old one is not found, and that would end the old file for good.
        val risky = phone.holdsCredentials(name) && phone.key().let { it == PhoneKey.GONE || it == PhoneKey.DOUBTFUL }
        if (risky) return null
        return try {
            phone.open(name).also { opened = it; epoch = replaced; lastFailure = null }
        } catch (e: Exception) {
            lastFailure = e
            note("Sealed credentials do not open now (${e.javaClass.simpleName}); nothing was deleted")
            null
        }
    }

    /** The cipher itself said that the content does not belong to this key; any other failure may pass. */
    private fun sealedWithAnotherKey(): Boolean =
        generateSequence<Throwable>(lastFailure) { it.cause }.take(MAX_CAUSES).any { it is AEADBadTagException }

    /** [mismatch]: at every attempt. */
    private fun unreadableForGood(mismatch: Boolean): Boolean = phone.holdsCredentials(name) && when (phone.key()) {
        PhoneKey.GONE -> true
        PhoneKey.PRESENT -> mismatch && phone.keyWorks()
        PhoneKey.DOUBTFUL, PhoneKey.SILENT -> false
    }

    private companion object {
        const val RETRIES = 2
        const val MAX_CAUSES = 8
        val LOCK = Any()
        /** Counts files set aside: no store goes on with, or writes back, what it had read before. */
        var replaced = 0
    }
}

/** The real phone. */
internal class AndroidKeyVault(private val context: Context,
                               private val alias: String = MasterKey.DEFAULT_MASTER_KEY_ALIAS) : KeyVaultPhone {
    override fun open(name: String): SharedPreferences {
        val master = MasterKey.Builder(context, alias).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        return EncryptedSharedPreferences.create(context, name, master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }

    override fun holdsCredentials(name: String): Boolean = file(name).let { it.isFile && it.length() > 0 }

    override fun key(): PhoneKey = runCatching {
        if (listed(alias)) PhoneKey.PRESENT else if (storeProvenWorking() && !listed(alias)) PhoneKey.GONE
        else PhoneKey.DOUBTFUL
    }.getOrDefault(PhoneKey.SILENT)

    private fun store() = KeyStore.getInstance(ANDROID).apply { load(null) }
    private fun listed(wanted: String) = store().let { it.containsAlias(wanted) || wanted in it.aliases().toList() }

    /** Android answers "no such key" also when its key store is out of order, so it must first find a new one. */
    private fun storeProvenWorking(): Boolean = runCatching {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID)
        generator.init(KeyGenParameterSpec.Builder(PROBE, KeyProperties.PURPOSE_ENCRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        generator.generateKey()
        try { listed(PROBE) } finally { runCatching { store().deleteEntry(PROBE) } }
    }.getOrDefault(false)

    override fun keyWorks(): Boolean = runCatching {
        val key = store().getKey(alias, null) as SecretKey
        val sample = PROBE.toByteArray()
        val seal = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key) }
        val sealed = seal.doFinal(sample)
        val unseal = Cipher.getInstance(CIPHER)
        unseal.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, seal.iv))
        unseal.doFinal(sealed).contentEquals(sample)
    }.getOrDefault(false)

    override fun setAside(name: String): Boolean = runCatching {
        val sealed = file(name).readBytes()
        val folder = File(context.noBackupFilesDir, ASIDE).also { it.mkdirs() }
        val copy = File.createTempFile("$name-${System.currentTimeMillis()}-", ".xml", folder)
        java.io.FileOutputStream(copy).use { it.write(sealed); it.fd.sync() }
        check(copy.readBytes().contentEquals(sealed)) { "The copy differs" }
        context.deleteSharedPreferences(name)
    }.getOrDefault(false)

    override fun pause() = Thread.sleep(PAUSE_MILLIS)

    private fun file(name: String) = File(File(context.applicationInfo.dataDir, "shared_prefs"), "$name.xml")

    internal companion object {
        const val ASIDE = "unreadable-keys"
        private const val ANDROID = "AndroidKeyStore"
        private const val PROBE = "eagle-key-store-probe"
        private const val CIPHER = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private const val PAUSE_MILLIS = 250L
    }
}
