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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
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

fun interface SemanticEmbeddingSource {
    suspend fun embedding(text: String, taskType: String): FloatArray
}

class GeminiSemanticMemory(
    private val context: Context,
    private val db: SovereignDatabase,
    private val testSource: SemanticEmbeddingSource? = null
) {
    private val client = OkHttpClient.Builder()
        .callTimeout(35, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .build()
    companion object { const val MODEL = "gemini-embedding-001" }

    private fun digest(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private suspend fun embed(text: String, type: String): FloatArray {
        require(SemanticCloudConsent.enabled(context)) { "SEMANTIC_CLOUD_CONSENT_REQUIRED" }
        require(text.length in 2..3000)
        require(type in setOf("RETRIEVAL_DOCUMENT", "RETRIEVAL_QUERY"))
        val values = testSource?.embedding(text, type) ?: remoteEmbed(text, type)
        check(values.size == 768 && values.all { it.isFinite() }) {
            "INVALID_EMBEDDING_VECTOR"
        }
        return values
    }

    private suspend fun remoteEmbed(text: String, type: String): FloatArray = withContext(Dispatchers.IO) {
        val key = GroqKeyStore(context, "gemini").read().trim()
        check(key.isNotBlank()) { "GEMINI_EMBEDDINGS_KEY_MISSING" }
        val body = JSONObject().put("model", "models/" + MODEL)
            .put("taskType", type)
            .put("outputDimensionality", 768)
            .put("content", JSONObject().put("parts", JSONArray()
                .put(JSONObject().put("text", text))))
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$MODEL:embedContent")
            .header("x-goog-api-key", key)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            val payload = it.body?.string().orEmpty()
                            if (!it.isSuccessful) throw IOException("Gemini embedding HTTP " + it.code)
                            val embedding = GeminiVectorDecoder.parse(payload)
                            if (continuation.isActive) continuation.resume(embedding)
                        } catch (e: Exception) {
                            if (continuation.isActive) continuation.resumeWithException(e)
                        }
                    }
                }
            })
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
        val queryVector = withTimeout(7000L) {
            embed(query.take(2000), "RETRIEVAL_QUERY")
        }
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
