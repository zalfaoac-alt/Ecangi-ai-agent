package org.ecangi.agent.cognitive

import java.text.Normalizer
import java.util.Locale
import kotlin.math.sqrt

/**
 * Offline, deterministic character/word hashing for approximate text matching.
 * This is NOT a trained neural embedding or multilingual semantic model.
 * Does not use the network, require model downloads or fabricate model vectors.
 */
object OfflineTextVector {
    const val DIMENSIONS = 256
    const val MODEL = "offline-lexical-ngrams-v1"

    fun embed(text: String): FloatArray {
        require(text.length <= 12000) { "Text exceeds offline indexing limit" }
        val cleaned = Normalizer.normalize(text, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(Regex("\\p{M}+"), "")
        val tokens = cleaned.split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 2 }.take(800)
        val vector = FloatArray(DIMENSIONS)
        for (token in tokens) {
            add(vector, "word:$token", 1.0f)
            val padded = "^$token$"
            if (padded.length >= 3) {
                for (i in 0..padded.length - 3) {
                    add(vector, "tri:" + padded.substring(i, i + 3), 0.35f)
                }
            }
        }
        var squared = 0.0
        for (value in vector) squared += value.toDouble() * value.toDouble()
        if (squared > 0.0) {
            val norm = sqrt(squared).toFloat()
            for (i in vector.indices) vector[i] /= norm
        }
        return vector
    }

    private fun add(values: FloatArray, feature: String, weight: Float) {
        val hash = feature.hashCode()
        val index = (hash and Int.MAX_VALUE) % DIMENSIONS
        values[index] += if ((hash and 0x10000) == 0) weight else -weight
    }

    fun similarity(first: String, second: String): Double =
        SemanticMath.cosine(embed(first), embed(second))
}
