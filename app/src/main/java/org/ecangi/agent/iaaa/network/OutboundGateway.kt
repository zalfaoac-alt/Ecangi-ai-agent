package org.ecangi.agent.iaaa.network

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import okhttp3.Interceptor
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.json.JSONArray
import org.json.JSONObject

/**
 * Every outbound request from the phone is recorded here, so the owner can see where data went.
 * The ledger keeps host, purpose, size and time only. Paths, query strings, bodies and keys are never stored.
 * On the phone it is saved sealed with the phone's memory key (AES-GCM, Keystore). With no key it is kept
 * in memory only: nothing is ever written in plain text.
 */
object OutboundGateway {
    data class Entry(val host: String, val purpose: String, val bytes: Long, val at: Long)

    const val MAX_ENTRIES = 500
    private const val FILE = "outbound_ledger.egm"
    private val ledger = ArrayDeque<Entry>()
    @Volatile private var file: File? = null

    /** Called once at app start. Loads the saved, sealed ledger if the phone key can open it. */
    @Synchronized fun init(filesDir: File) {
        file = File(filesDir, FILE)
        ledger.clear()
        load()
    }

    /** Host only, lowercase. "https://api.x.com/v1/a?key=1" → "api.x.com". */
    fun hostOf(url: String): String = URL(url).host.lowercase()

    @Synchronized fun record(url: String, purpose: String, bytes: Long, now: Long = System.currentTimeMillis()): Entry {
        require(purpose.isNotBlank()) { "purpose required" }
        require(bytes >= 0) { "size cannot be negative" }
        val entry = Entry(hostOf(url), purpose, bytes, now)
        ledger.addLast(entry)
        while (ledger.size > MAX_ENTRIES) ledger.removeFirst()
        save()
        return entry
    }

    @Synchronized fun entries(): List<Entry> = ledger.toList()

    /** Records the request, then opens the connection. */
    fun open(url: String, purpose: String, bodyBytes: Long = 0): HttpURLConnection {
        record(url, purpose, bodyBytes)
        return URL(url).openConnection() as HttpURLConnection
    }

    /** OkHttp interceptor for the app's clients: records the call, never blocks or changes it. */
    fun interceptor(purpose: String): Interceptor = Interceptor { chain ->
        val request = chain.request()
        runCatching { record(request.url.toString(), purpose, request.body?.contentLength()?.coerceAtLeast(0) ?: 0) }
        chain.proceed(request)
    }

    private fun save() {
        val f = file ?: return
        val key = DeviceKey.get() ?: return
        val arr = JSONArray()
        ledger.forEach { e ->
            arr.put(JSONObject().put("host", e.host).put("purpose", e.purpose).put("bytes", e.bytes).put("at", e.at))
        }
        val tmp = File(f.parentFile, f.name + ".tmp")
        runCatching {
            tmp.writeBytes(MemoryCrypto.seal(key, arr.toString().toByteArray(Charsets.UTF_8)))
            check(tmp.renameTo(f)) { "ledger rename failed" }
        }
    }

    private fun load() {
        val f = file ?: return
        if (!f.isFile) return
        val key = DeviceKey.get() ?: return
        runCatching {
            val arr = JSONArray(MemoryCrypto.open(key, f.readBytes()).toString(Charsets.UTF_8))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                ledger.addLast(Entry(o.getString("host"), o.getString("purpose"), o.getLong("bytes"), o.getLong("at")))
            }
            while (ledger.size > MAX_ENTRIES) ledger.removeFirst()
        }
    }

    /** For tests only: forget the loaded state and the file path. */
    @Synchronized internal fun resetForTests() { file = null; ledger.clear() }
}
