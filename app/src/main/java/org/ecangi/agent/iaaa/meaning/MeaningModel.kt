package org.ecangi.agent.iaaa.meaning

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.LongBuffer
import kotlin.math.sqrt

/** Turns a text into a short list of numbers that lies close to that of any text meaning the same, in any language. */
internal interface Meaning : AutoCloseable {
    /** [question]: he asks; otherwise it is something remembered. */
    fun of(text: String, question: Boolean): FloatArray
}

/** EmbeddingGemma on the phone's own processor: nothing leaves, and it works without a network. */
internal class MeaningModel(model: File, pieces: File) : Meaning {
    private val cut = PieceTokenizer(pieces.readBytes())
    private val env = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { o -> o.setIntraOpNumThreads(THREADS)
        env.createSession(model.path, o) }

    @Synchronized override fun of(text: String, question: Boolean): FloatArray {
        val ids = cut.encode((if (question) ASKED else KEPT) + text)
        val shape = longArrayOf(1, ids.size.toLong())
        return OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape).use { input ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { 1 }), shape).use { all ->
                session.run(mapOf("input_ids" to input, "attention_mask" to all), setOf(OUT)).use { out ->
                    short((out.get(OUT).get() as OnnxTensor).floatBuffer.let {
                        b -> FloatArray(b.remaining()).also(b::get) }) } } }
    }

    @Synchronized override fun close() = session.close()

    companion object {
        /** The model is trained so that its first numbers already carry the meaning. */
        const val SIZE = 256
        private const val THREADS = 4
        private const val OUT = "sentence_embedding"
        private const val ASKED = "task: search result | query: "
        private const val KEPT = "title: none | text: "

        internal fun short(all: FloatArray): FloatArray {
            val first = all.copyOf(minOf(SIZE, all.size))
            val length = sqrt(first.sumOf { it.toDouble() * it }).toFloat()
            return if (length > 0) FloatArray(first.size) { first[it] / length } else first
        }
    }
}
