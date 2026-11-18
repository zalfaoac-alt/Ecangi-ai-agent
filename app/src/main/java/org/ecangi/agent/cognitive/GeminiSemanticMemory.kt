package org.ecangi.agent.cognitive

import android.content.Context
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.SovereignDatabase
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Explicit opt-in: this service sends the indexable fact/query to Google Gemini.
 * It never transmits private memory when the option is disabled.
 */
object SemanticCloudConsent {
    fun enabled(context: Context): Boolean =
        context.getSharedPreferences("ignacio_semantic_privacy", Context.MODE_PRIVATE)
            .getBoolean("gemini_embedding_opt_in", false)

    fun setEnabled(context: Context, enabled: Boolean) {
        check(context.getSharedPreferences("ignacio_semantic_privacy", Context.MODE_PRIVATE)
            .edit().putBoolean("gemini_embedding_opt_in", enabled).commit()) {
            "Failed to persist semantic indexing consent"
        }
    }
}

internal object GeminiVectorDecoder {
    fun parse(json: String): FloatArray {
        val values = JSONObject(json).getJSONObject("embedding").getJSONArray("values")
        require(values.length() == 768) { "Embedding response must be 768 dimensions" }
        return FloatArray(values.length()) { i -> values.getDouble(i).toFloat() }.also {
            require(it.all { f -> f.isFinite() })
        }
    }
}

class GeminiSemanticMemory(
    private val context: Context,
    private val db: SovereignDatabase
) {
    private val client = OkHttpClient.Builder()
        .callTimeout(35, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .build()
    companion object { const val MODEL = "gemini-embedding-001" }

    private fun digest(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private suspend fun embed(text: String, type: String): FloatArray = withContext(Dispatchers.IO) {
        require(SemanticCloudConsent.enabled(context)) { "SEMANTIC_CLOUD_CONSENT_REQUIRED" }
        require(text.length in 2..3000)
        require(type in setOf("RETRIEVAL_DOCUMENT", "RETRIEVAL_QUERY"))
        val key = GroqKeyStore(context, "gemini").read().trim()
        check(key.isNotBlank()) { "GEMINI_EMBEDDINGS_KEY_MISSING" }
        val body = JSONObject().put("model", "models/" + MODEL)
            .put("taskType", type)
            .put("output_dimensionality", 768)
            .put("content", JSONObject().put("parts", JSONArray()
                .put(JSONObject().put("text", text))))
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$MODEL:embedContent")
            .header("x-goog-api-key", key)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            val payload = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("Gemini embedding HTTP " + response.code)
            GeminiVectorDecoder.parse(payload)
        }
    }

    /** Stores actual model output, and verifies it can be read after writing. */
    suspend fun indexApprovedFact(key: String): String {
        val id = CognitiveFactPolicy.recordId(key)
        val record = db.dao().memory(id) ?: error("APPROVED_FACT_NOT_FOUND")
        check(record.kind == "approved_fact") { "UNAPPROVED_FACT" }
        val json = JSONObject(record.content)
        val factKey = json.getString("key")
        val factValue = json.getString("value")
        val source = factKey + ": " + factValue
        val hash = digest(source)
        val old = db.dao().semanticVector(id)
        if (old?.model == MODEL && old.textSha256 == hash) return "ALREADY_INDEXED"
        val embedding = embed(source, "RETRIEVAL_DOCUMENT")
        val row = SemanticMemoryVector(id, MODEL, embedding.size,
            SemanticMath.encode(embedding), hash, System.currentTimeMillis())
        db.dao().upsertSemanticVector(row)
        val readBack = db.dao().semanticVector(id) ?: error("VECTOR_READBACK_FAILED")
        check(readBack.textSha256 == hash && readBack.dimensions == embedding.size &&
            readBack.vector.contentEquals(row.vector)) { "VECTOR_PERSISTENCE_FAILED" }
        return "VECTOR_INDEXED_AND_READ_BACK"
    }

    suspend fun recall(query: String, limit: Int = 8): List<ApprovedFact> {
        require(limit in 1..12)
        if (!SemanticCloudConsent.enabled(context) || query.isBlank()) return emptyList()
        val stored = db.dao().recentSemanticVectors(256)
            .filter { it.model == MODEL && it.dimensions == 768 }
        if (stored.isEmpty()) return emptyList()
        val queryVector = embed(query.take(2000), "RETRIEVAL_QUERY")
        return stored.mapNotNull { row ->
            val memory = db.dao().memory(row.key) ?: return@mapNotNull null
            if (memory.kind != "approved_fact") return@mapNotNull null
            val json = runCatching { JSONObject(memory.content) }.getOrNull()
                ?: return@mapNotNull null
            val key = json.optString("key")
            val value = json.optString("value")
            if (digest(key + ": " + value) != row.textSha256) return@mapNotNull null
            val score = SemanticMath.cosine(queryVector,
                SemanticMath.decode(row.vector, row.dimensions))
            ApprovedFact(key, value, memory.sourceId.orEmpty(), memory.createdAt) to score
        }.sortedByDescending { it.second }.take(limit).map { it.first }
    }
}
