package org.ecangi.agent.iaaa.meaning

import java.io.File
import java.security.MessageDigest
import java.util.Base64
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONObject

/**
 * The meaning of every remembered text, kept sealed beside the memory under a fingerprint of the text. A text that is
 * not here yet is asked for and learnt after the answer; one that no store holds any more is dropped on the next sweep.
 */
internal class MeaningIndex(private val file: File) {
    private val kept = HashMap<String, ByteArray>()
    private val wanted = LinkedHashSet<String>()
    private var met: HashSet<String>? = null
    private var loaded = false
    private var changed = false
    private var over = false

    /** How close each of [docs] is to [query], from -1 to 1; null for one not learnt yet, which is then wanted. */
    @Synchronized fun near(query: FloatArray, docs: List<String>): List<Float?> {
        load()
        return docs.map { doc ->
            val key = key(doc)
            met?.add(key)
            kept[key]?.let { near(query, it) } ?: null.also { if (doc.isNotBlank()) wanted += doc }
        }
    }

    @Synchronized fun want(docs: List<String>) { load(); docs.forEach { doc -> val key = key(doc); met?.add(key)
        if (key !in kept && doc.isNotBlank()) wanted += doc } }

    @Synchronized fun next(): String? = wanted.firstOrNull()
    val waiting: Int @Synchronized get() = wanted.size
    @Synchronized fun size(): Int { load(); return kept.size }

    @Synchronized fun learnt(text: String, meaning: FloatArray?) {
        wanted -= text
        if (meaning != null && !over) { load(); kept[key(text)] = pack(meaning); changed = true }
    }

    /** From now until [swept] every text that is looked at is noted. */
    @Synchronized fun sweep() { met = HashSet() }
    @Synchronized fun swept() {
        val seen = met ?: return
        met = null; load()
        if (kept.keys.retainAll(seen)) changed = true
    }

    @Synchronized fun save() {
        if (!changed || over) return
        val out = JSONObject(); kept.forEach { (k, v) -> out.put(k, Base64.getEncoder().encodeToString(v)) }
        SecureJson.write(file, out.toString())
        changed = false
    }

    /** He switched it off: work that is still under way writes nothing any more. */
    @Synchronized fun end() { over = true; loaded = true; kept.clear(); wanted.clear() }

    /** It can always be made again from the memory itself, so a broken file is only an empty one. */
    private fun load() {
        if (loaded) return
        loaded = true
        runCatching { SecureJson.read(file) { text -> val all = JSONObject(text)
            all.keys().forEach { kept[it] = Base64.getDecoder().decode(all.getString(it)) } } }
            .onFailure { kept.clear() }
    }

    companion object {
        private const val STEP = 127f
        fun key(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).let {
            Base64.getEncoder().withoutPadding().encodeToString(it.copyOf(KEY)) }
        private const val KEY = 15
        /** A byte for each number: a quarter of the space, and no order of two texts changed in the trial. */
        internal fun pack(v: FloatArray): ByteArray = ByteArray(v.size) { Math.round(v[it] * STEP).toByte() }
        /** A long text is kept in parts, one after another: it is as near as its nearest part. */
        internal fun near(q: FloatArray, d: ByteArray): Float = if (
            q.isEmpty() || d.size < q.size || d.size % q.size != 0) -1f
            else (d.indices step q.size).maxOf { dot(q, d.copyOfRange(it, it + q.size)) }
        internal fun dot(q: FloatArray, d: ByteArray): Float {
            if (q.size != d.size) return -1f
            var sum = 0f; var own = 0f
            for (i in q.indices) { sum += q[i] * d[i]; own += d[i] * d[i].toFloat() }
            return if (own > 0) sum / kotlin.math.sqrt(own) else -1f
        }
    }
}
