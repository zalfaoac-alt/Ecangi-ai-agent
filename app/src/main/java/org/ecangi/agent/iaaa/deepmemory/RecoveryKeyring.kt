package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

private fun text(b: ByteArray) = Base64.getEncoder().encodeToString(b)
private fun bytes(s: String) = Base64.getDecoder().decode(s)

/** Whether the credential that opened [proof] is still the one in [now]: a replacement always has a new salt. */
private fun sameSecret(proof: BackupEnvelope.Opened, now: BackupEnvelope.Header): Boolean {
    fun salt(h: BackupEnvelope.Header) = h.slots.single { it.credential == proof.credential }.salt
    return salt(proof.header).contentEquals(salt(now))
}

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

    /**
     * [derived]: what each credential turns into (PBKDF2), kept sealed beside the backup key it opens. With it a new
     * backup key can be wrapped for the credentials that stay, without asking him to type them.
     * [stale]: a credential was replaced while another one's [derived] was unknown; the backup key still has to change.
     * [earlier]: the last backup keys before this one, by backup id, to tell a good older copy from a broken one.
     */
    class State(val key: SecretKey, val header: BackupEnvelope.Header, val verifiedAt: Map<Credential, Long>,
                val derived: Map<Credential, SecretKey> = emptyMap(), val stale: Boolean = false,
                val earlier: Map<String, SecretKey> = emptyMap()) {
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
        val state = State(key, BackupEnvelope.Header(id, listOf(slot)), emptyMap(),
            mapOf(Credential.PASSPHRASE to derived))
        return state.takeIf { store(phone, it) }
    }

    /**
     * Adds or replaces one credential; the others go on working and every backup already written stays as it is.
     * After a replacement the backup key changes too: whoever had the old secret opens nothing written from now on.
     */
    fun set(credential: Credential, secret: CharArray): Boolean = synchronized(LOCK) {
        val phone = device() ?: return false
        val before = state()
        val key = before?.key ?: KeyWrap.newKey()
        val id = before?.header?.id ?: KeyWrap.random(BackupEnvelope.ID_BYTES)
        val by = KeyWrap.derive(credential,
            if (credential.written) requireNotNull(RecoveryCode.normalize(secret)) else secret)
        val slots = before?.header?.slots.orEmpty().filter { it.credential != credential } +
            KeyWrap.wrap(id, credential, by, key)
        val replaced = before != null && credential in before.credentials
        store(phone, renewed(State(key, BackupEnvelope.Header(id, slots), before?.verifiedAt.orEmpty() - credential,
            before?.derived.orEmpty() + (credential to by.key), before?.stale == true || replaced,
            before?.earlier.orEmpty())))
    }

    /** A new backup key under a new id, so files of the old key are neither reused nor overwritten. */
    private fun renewed(s: State): State {
        if (!s.stale || !s.derived.keys.containsAll(s.credentials)) return s
        val key = KeyWrap.newKey()
        val id = KeyWrap.random(BackupEnvelope.ID_BYTES)
        return State(key, BackupEnvelope.Header(id, s.header.slots.map {
            KeyWrap.wrap(id, it.credential, KeyWrap.Derived(s.derived.getValue(it.credential), it.salt, it.iterations),
                key)
        }), s.verifiedAt, s.derived,
            earlier = (s.earlier.toList() + (MemoryBackupSlots.namespace(s.header.id) to s.key))
                .takeLast(EARLIER).toMap())
    }

    /** [proof]: the backup he just opened. Without the same salt here, that credential was replaced meanwhile. */
    fun markVerified(credential: Credential, now: Long, proof: BackupEnvelope.Opened? = null): Boolean =
        synchronized(LOCK) {
            val phone = device()
            val s = state()
            val known = s != null && credential in s.credentials && (proof == null || sameSecret(proof, s.header))
            phone != null && s != null && known && store(phone, renewed(State(s.key, s.header,
                s.verifiedAt + (credential to now), s.derived + listOfNotNull(proof?.let { credential to it.derived }), s.stale, s.earlier)))
        }

    /** After a restore on a new phone: the same credentials go on working there. Never replaces existing ones. */
    fun adopt(opened: BackupEnvelope.Opened, now: Long): Boolean = synchronized(LOCK) {
        val phone = device() ?: return false
        state() == null && store(phone, State(opened.key, opened.header, mapOf(opened.credential to now),
            mapOf(opened.credential to opened.derived)))
    }

    private fun store(phone: SecretKey, s: State): Boolean {
        val slots = JSONArray()
        s.header.slots.forEach { slot ->
            slots.put(JSONObject().put("credential", slot.credential.name).put("iterations", slot.iterations)
                .put("salt", text(slot.salt)).put("wrapped", text(slot.wrapped))
                .put("verified", s.verifiedAt[slot.credential] ?: 0L)
                .put("derived", s.derived[slot.credential]?.let { text(MemoryCrypto.seal(phone, it.encoded)) }))
        }
        return saved.write(JSONObject().put("v", 1).put("id", text(s.header.id))
            .put("key", text(MemoryCrypto.seal(phone, s.key.encoded))).put("slots", slots)
            .put("stale", s.stale).put("earlier", JSONArray().apply {
                s.earlier.forEach { (id, key) ->
                    put(JSONObject().put("id", id).put("key", text(MemoryCrypto.seal(phone, key.encoded))))
                }
            }).toString())
    }

    private fun decode(phone: SecretKey, o: JSONObject): State {
        val rows = o.getJSONArray("slots").let { a -> List(a.length()) { a.getJSONObject(it) } }
        fun credential(row: JSONObject) = Credential.valueOf(row.getString("credential"))
        return State(SecretKeySpec(MemoryCrypto.open(phone, bytes(o.getString("key"))), "AES"),
            BackupEnvelope.Header(bytes(o.getString("id")), rows.map {
                KeyWrap.Slot(credential(it), it.getInt("iterations"), bytes(it.getString("salt")),
                    bytes(it.getString("wrapped")))
            }),
            rows.filter { it.getLong("verified") > 0 }.associate { credential(it) to it.getLong("verified") },
            rows.filter { it.has("derived") }.associate {
                credential(it) to SecretKeySpec(MemoryCrypto.open(phone, bytes(it.getString("derived"))), "AES")
            }, o.optBoolean("stale"),
            (o.optJSONArray("earlier") ?: JSONArray()).let { a -> List(a.length()) { a.getJSONObject(it) } }.associate {
                it.getString("id") to SecretKeySpec(MemoryCrypto.open(phone, bytes(it.getString("key"))), "AES")
            })
    }

    companion object {
        private val LOCK = Any()
        private const val EARLIER = 8
        private const val PREFS = "deepmemory"
        private const val RING = "recovery_ring"
        private const val OF_LOST = "_of_lost_key"
        private const val RING_LOST = "$RING$OF_LOST"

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

        /**
         * The phone's key is gone, so what it sealed cannot be used; kept under other names, never deleted. Repeating
         * it changes nothing, and a second loss never replaces what the first one kept.
         */
        fun setAside(context: Context, now: Long = System.currentTimeMillis()): Boolean {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val edit = prefs.edit()
            mapOf(RING to RING_LOST, "backup_key" to "backup_key$OF_LOST", "backup_salt" to "backup_salt$OF_LOST")
                .forEach { (from, to) ->
                    prefs.getString(from, null)?.let { value ->
                        edit.putString(if (prefs.contains(to)) "$to-$now" else to, value).remove(from)
                    }
                }
            return edit.commit()
        }
    }
}
