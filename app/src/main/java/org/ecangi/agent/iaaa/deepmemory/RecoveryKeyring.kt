package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * The backup key and the credentials that open it. On this phone the key is sealed by Android Keystore, so backups run
 * by themselves and a forgotten passphrase is replaced without the old one and without touching any memory.
 * [verifiedAt] is set only after the owner typed that credential and it really opened a backup.
 */
internal class RecoveryKeyring(private val saved: Saved, private val device: () -> SecretKey? = DeviceKey::get) {
    interface Saved {
        fun read(): String?
        /** Durable before it returns true. */
        fun write(text: String): Boolean
        /** The single passphrase key of earlier versions (sealed) and its salt. */
        fun earlier(): Pair<ByteArray, ByteArray>?
    }

    class State(val key: SecretKey, val header: BackupEnvelope.Header, val verifiedAt: Map<Credential, Long>) {
        val credentials get() = header.slots.map { it.credential }.toSet()
        val verified get() = verifiedAt.keys
    }

    /** null = nothing enrolled yet, or the phone's own key is unavailable (then nothing is replaced either). */
    fun state(): State? = synchronized(LOCK) {
        val phone = device() ?: return null
        val text = saved.read() ?: return fromEarlier(phone)
        decode(phone, JSONObject(text))
    }

    /** Something was enrolled here, even if it cannot be read right now. */
    fun enrolled() = saved.read() != null || saved.earlier() != null

    private fun fromEarlier(phone: SecretKey): State? {
        val (sealed, salt) = saved.earlier() ?: return null
        val derived = SecretKeySpec(MemoryCrypto.open(phone, sealed), "AES")
        val id = KeyWrap.random(BackupEnvelope.ID_BYTES)
        val key = KeyWrap.newKey()
        val slot = KeyWrap.wrap(id, Credential.PASSPHRASE,
            KeyWrap.Derived(derived, salt, MemoryCrypto.ITERATIONS), key)
        return State(key, BackupEnvelope.Header(id, listOf(slot)), emptyMap()).takeIf { store(phone, it) }
    }

    /** Adds or replaces one credential. The others, and every backup already written, stay as they are. */
    fun set(credential: Credential, secret: CharArray): Boolean = synchronized(LOCK) {
        val phone = device() ?: return false
        val before = state()
        val key = before?.key ?: KeyWrap.newKey()
        val id = before?.header?.id ?: KeyWrap.random(BackupEnvelope.ID_BYTES)
        val material = if (credential.written) requireNotNull(RecoveryCode.normalize(secret)) else secret
        val slots = before?.header?.slots.orEmpty().filter { it.credential != credential } +
            KeyWrap.wrap(id, credential, material, key)
        store(phone, State(key, BackupEnvelope.Header(id, slots), before?.verifiedAt.orEmpty() - credential))
    }

    fun markVerified(credential: Credential, now: Long): Boolean = synchronized(LOCK) {
        val phone = device()
        val s = state()
        phone != null && s != null && credential in s.credentials &&
            store(phone, State(s.key, s.header, s.verifiedAt + (credential to now)))
    }

    /** After a restore on a new phone: the same credentials go on working there. Never replaces existing ones. */
    fun adopt(opened: BackupEnvelope.Opened, now: Long): Boolean = synchronized(LOCK) {
        val phone = device() ?: return false
        state() == null && store(phone, State(opened.key, opened.header, mapOf(opened.credential to now)))
    }

    private fun store(phone: SecretKey, s: State): Boolean {
        val slots = JSONArray()
        s.header.slots.forEach { slot ->
            slots.put(JSONObject().put("credential", slot.credential.name).put("iterations", slot.iterations)
                .put("salt", text(slot.salt)).put("wrapped", text(slot.wrapped))
                .put("verified", s.verifiedAt[slot.credential] ?: 0L))
        }
        return saved.write(JSONObject().put("v", 1).put("id", text(s.header.id))
            .put("key", text(MemoryCrypto.seal(phone, s.key.encoded))).put("slots", slots).toString())
    }

    private fun decode(phone: SecretKey, o: JSONObject): State {
        val rows = o.getJSONArray("slots").let { a -> List(a.length()) { a.getJSONObject(it) } }
        fun credential(row: JSONObject) = Credential.valueOf(row.getString("credential"))
        return State(SecretKeySpec(MemoryCrypto.open(phone, bytes(o.getString("key"))), "AES"),
            BackupEnvelope.Header(bytes(o.getString("id")), rows.map {
                KeyWrap.Slot(credential(it), it.getInt("iterations"), bytes(it.getString("salt")),
                    bytes(it.getString("wrapped")))
            }),
            rows.filter { it.getLong("verified") > 0 }.associate { credential(it) to it.getLong("verified") })
    }

    private fun text(b: ByteArray) = Base64.getEncoder().encodeToString(b)
    private fun bytes(s: String) = Base64.getDecoder().decode(s)

    companion object {
        private val LOCK = Any()
        private const val PREFS = "deepmemory"
        private const val RING = "recovery_ring"
        private const val RING_LOST = "recovery_ring_of_lost_key"

        fun of(context: Context): RecoveryKeyring {
            DeviceKey.init(context)
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            fun value(name: String) = prefs.getString(name, null)?.let { Base64.getDecoder().decode(it) }
            return RecoveryKeyring(object : Saved {
                override fun read() = prefs.getString(RING, null)
                override fun write(text: String) = prefs.edit().putString(RING, text).commit()
                override fun earlier() = value("backup_key")?.let { key -> value("backup_salt")?.let { key to it } }
            })
        }

        /** The phone's key is gone, so what it sealed cannot be used; kept under another name, never deleted. */
        fun setAside(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return prefs.edit().putString(RING_LOST, prefs.getString(RING, null)).remove(RING)
                .remove("backup_key").remove("backup_salt").commit()
        }
    }
}
