package org.ecangi.agent.cognitive

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Embeddings are real vectors supplied by a compatible embedding model, never invented values. */
@Entity(tableName = "semantic_memory_vectors")
data class SemanticMemoryVector(
    @PrimaryKey val key: String,
    val model: String,
    val dimensions: Int,
    val vector: ByteArray,
    val textSha256: String,
    val updatedAt: Long
)

object SemanticMath {
    fun encode(values: FloatArray): ByteArray {
        require(values.size in 1..3072)
        require(values.all { it.isFinite() })
        return ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { b ->
            values.forEach { b.putFloat(it) }
        }.array()
    }

    fun decode(bytes: ByteArray, dimensions: Int): FloatArray {
        require(dimensions in 1..3072 && bytes.size == dimensions * 4)
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(dimensions) { b.float.also { require(it.isFinite()) } }
    }

    fun cosine(a: FloatArray, b: FloatArray): Double {
        require(a.size == b.size && a.isNotEmpty())
        var dot = 0.0
        var aa = 0.0
        var bb = 0.0
        for (i in a.indices) {
            dot += a[i].toDouble() * b[i]
            aa += a[i].toDouble() * a[i]
            bb += b[i].toDouble() * b[i]
        }
        return if (aa <= 0.0 || bb <= 0.0) 0.0 else
            (dot / (sqrt(aa) * sqrt(bb))).coerceIn(-1.0, 1.0)
    }
}
