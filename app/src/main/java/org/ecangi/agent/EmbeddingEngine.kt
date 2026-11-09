package org.ecangi.agent

import android.content.Context
import android.util.Log
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.sqrt

/** Optional semantic memory. Never stores API keys or falls back to fake embeddings. */
class EmbeddingEngine(context: Context) {
    private val app = context.applicationContext
    private val db = object : SQLiteOpenHelper(app, "ignacio-embeddings-v1.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS vectors (id INTEGER PRIMARY KEY AUTOINCREMENT, conversation TEXT NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, embedding TEXT NOT NULL DEFAULT '')")
        }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }
    private fun embed(text: String, key: String, task: String): DoubleArray {
        require(key.isNotBlank())
        val connection = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-embedding-001:embedContent").openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 10000
            connection.readTimeout = 20000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("x-goog-api-key", key)
            val body = JSONObject().put("model", "models/gemini-embedding-001")
                .put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text.take(4000)))))
                .put("taskType", task)
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code != 200) throw EmbeddingHttpException(code)
            val values = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                .getJSONObject("embedding").getJSONArray("values")
            DoubleArray(values.length()) { values.getDouble(it) }
        } finally { connection.disconnect() }
    }
    private class EmbeddingHttpException(val status: Int) : Exception()
    private fun safeEmbed(text: String, key: String, task: String): DoubleArray? {
        if (key.isBlank()) return null
        return try { embed(text, key, task) } catch (e: Exception) {
            Log.e("IgnacioMemory", "Gemini Embedding failed, falling back to local text search; HTTP=" +
                ((e as? EmbeddingHttpException)?.status?.toString() ?: "unknown") +
                "; type=" + e.javaClass.simpleName)
            null
        }
    }
    fun remember(conversation: String, role: String, content: String, key: String) {
        if (content.isBlank()) return
        val text = content.take(4000)
        val values = android.content.ContentValues().apply {
            put("conversation", conversation); put("role", role)
            put("content", text); put("embedding", "")
        }
        val id = db.writableDatabase.insertOrThrow("vectors", null, values)
        val vector = safeEmbed(text, key, "RETRIEVAL_DOCUMENT") ?: return
        val update = android.content.ContentValues().apply {
            put("embedding", JSONArray(vector.toList()).toString())
        }
        db.writableDatabase.update("vectors", update, "id=?", arrayOf(id.toString()))
    }
    private fun localRecall(query: String, limit: Int): List<String> {
        val tokens = query.trim().split(Regex("\\s+")).filter { it.length >= 2 }.take(6)
        if (tokens.isEmpty()) return emptyList()
        val where = tokens.joinToString(" OR ") { "content LIKE ?" }
        val args = tokens.map { "%" + it + "%" }.toTypedArray()
        val results = mutableListOf<String>()
        db.readableDatabase.rawQuery("SELECT content FROM vectors WHERE " + where +
            " ORDER BY id DESC LIMIT " + limit, args).use { cursor ->
            while (cursor.moveToNext()) results.add(cursor.getString(0))
        }
        return results
    }
    fun recall(query: String, key: String, limit: Int = 5): List<String> {
        if (query.isBlank()) return emptyList()
        val n = limit.coerceIn(1, 5)
        val q = safeEmbed(query, key, "RETRIEVAL_QUERY") ?: return localRecall(query, n)
        return try {
            val candidates = mutableListOf<Pair<Double, String>>()
            db.readableDatabase.rawQuery("SELECT content,embedding FROM vectors WHERE embedding != '' ORDER BY id DESC LIMIT 1500", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val v = JSONArray(cursor.getString(1))
                    if (v.length() != q.size) continue
                    var dot = 0.0; var a = 0.0; var b = 0.0
                    for (i in q.indices) {
                        val x = q[i]; val y = v.getDouble(i)
                        dot += x * y; a += x * x; b += y * y
                    }
                    if (a > 0 && b > 0) candidates.add((dot / sqrt(a * b)) to cursor.getString(0))
                }
            }
            (candidates.sortedByDescending { it.first }.take(n).map { it.second } +
                localRecall(query, n)).distinct().take(n)
        } catch (e: Exception) {
            Log.e("IgnacioMemory", "Vector search failed; using local text search: " + e.javaClass.simpleName)
            localRecall(query, n)
        }
    }
}
