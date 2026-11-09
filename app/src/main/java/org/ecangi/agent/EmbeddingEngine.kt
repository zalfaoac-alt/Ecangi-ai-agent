package org.ecangi.agent

import android.content.Context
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
            db.execSQL("CREATE TABLE IF NOT EXISTS vectors (id INTEGER PRIMARY KEY AUTOINCREMENT, conversation TEXT NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, embedding TEXT NOT NULL)")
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
            check(connection.responseCode == 200) { "Embedding provider unavailable" }
            val values = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                .getJSONObject("embedding").getJSONArray("values")
            DoubleArray(values.length()) { values.getDouble(it) }
        } finally { connection.disconnect() }
    }
    fun remember(conversation: String, role: String, content: String, key: String) {
        if (content.isBlank() || key.isBlank()) return
        val vector = embed(content, key, "RETRIEVAL_DOCUMENT")
        val values = android.content.ContentValues().apply {
            put("conversation", conversation); put("role", role)
            put("content", content.take(4000)); put("embedding", JSONArray(vector.toList()).toString())
        }
        db.writableDatabase.insertOrThrow("vectors", null, values)
    }
    fun recall(query: String, key: String, limit: Int = 5): List<String> {
        if (query.isBlank() || key.isBlank()) return emptyList()
        val q = embed(query, key, "RETRIEVAL_QUERY")
        val candidates = mutableListOf<Pair<Double, String>>()
        db.readableDatabase.rawQuery("SELECT content,embedding FROM vectors ORDER BY id DESC LIMIT 1500", null).use { cursor ->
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
        return candidates.sortedByDescending { it.first }.take(limit.coerceIn(1, 5)).map { it.second }
    }
}
