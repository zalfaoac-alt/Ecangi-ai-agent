package org.ecangi.agent.iaaa.foresight

import android.content.Context
import java.io.File
import java.util.UUID
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray

/** Every forecast since the first, sealed on the phone. A wrong one stays: without it the record would flatter. */
internal class ForecastStore(private val file: File) {
    fun all(): List<Forecast> = synchronized(LOCK) { read() }
    fun get(id: String): Forecast? = all().firstOrNull { it.id == id }

    fun add(make: (String) -> Forecast): Forecast = synchronized(LOCK) {
        make(UUID.randomUUID().toString().take(ID_LENGTH)).also { write(read() + it) }
    }

    fun update(id: String, edit: (Forecast) -> Forecast): Forecast? = synchronized(LOCK) {
        val rows = read()
        val new = edit(rows.firstOrNull { it.id == id } ?: return null)
        write(rows.map { if (it.id == id) new else it })
        new
    }

    /** From a copy of his memory: adds what this phone lacks. */
    fun mergeFrom(copy: List<Forecast>): Int = synchronized(LOCK) {
        val rows = read()
        val missing = copy.filter { f -> rows.none { it.id == f.id } }
        if (missing.isNotEmpty()) write(rows + missing)
        missing.size
    }

    fun remove(id: String): Boolean = synchronized(LOCK) {
        val rows = read()
        val left = rows.filterNot { it.id == id }
        // Twice: the previous version kept beside the file still named it.
        if (left.size != rows.size) repeat(2) { write(left) }
        left.size != rows.size
    }

    private fun read(): List<Forecast> = SecureJson.text(file)?.let { ForecastCodec.decode(JSONArray(it)) }.orEmpty()
    private fun write(rows: List<Forecast>) = SecureJson.write(file, ForecastCodec.encode(rows).toString())

    companion object {
        const val FILE_NAME = "forecasts.json"
        private val LOCK = Any()
        private const val ID_LENGTH = 8
        fun of(context: Context): ForecastStore {
            DeviceKey.init(context)
            return ForecastStore(File(context.filesDir, FILE_NAME))
        }
    }
}
