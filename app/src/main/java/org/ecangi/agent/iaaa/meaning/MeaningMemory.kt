package org.ecangi.agent.iaaa.meaning

import android.content.Context
import java.io.File
import java.util.concurrent.Executors
import org.ecangi.agent.iaaa.deepmemory.FactExtractor
import org.ecangi.agent.iaaa.deepmemory.HybridRetriever

/**
 * Search by meaning beside the search by words: "my salary" finds "my monthly income". Everything happens on the phone.
 * Without the model, or while it is not ready, the search by words answers alone as before.
 */
internal class MeaningMemory(val index: MeaningIndex, private val open: () -> Meaning?, private val onMain: () ->
    Boolean = { false },
                             private val clock: () -> Long = System::currentTimeMillis,
                             private val later: (() -> Unit) -> Unit = {
                                 work -> LINE.execute(work) }) : HybridRetriever.Near {
    private var model: Meaning? = null
    private var failedAt = 0L
    private var used = 0L
    private var learning = false
    @Volatile private var over = false
    private var asked: kotlin.Pair<String, FloatArray>? = null

    /** Null: no help from meaning this time. */
    override fun scores(query: String, docs: List<String>): List<Float?>? {
        val asked = !over && !onMain() && query.isNotBlank() && docs.isNotEmpty()
        val q = if (asked) question(query) else null
        return if (q == null) null else index.near(q, docs).also { if (index.waiting > 0) learnLater() }
    }

    private fun question(query: String): FloatArray? = synchronized(this) {
        asked?.takeIf { it.first == query }?.second ?: think(query, true)?.also { asked = query to it }
    }

    private fun think(text: String, question: Boolean): FloatArray? = synchronized(this) {
        if (failedAt > 0 && clock() - failedAt < REST) return null
        // A phone that cannot hold the model says so with an Error as well; the memory works on without it.
        try {
            val mind = model ?: open()?.also { model = it } ?: return null
            used = clock()
            mind.of(text, question)
        } catch (e: InterruptedException) { throw e } catch (e: ThreadDeath) { throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
            failedAt = clock(); drop(); null
        }
    }

    private fun learnLater() {
        synchronized(this) {
            if (learning) return
            learning = true
        }
        later { try { learn() } finally { synchronized(this) { learning = false } } }
    }

    /** Learns what is still wanted; [go] is asked before each text. Returns how many were learnt. */
    fun learn(go: () -> Boolean = { true }): Int {
        var done = 0
        while (!over && go()) {
            val text = index.next() ?: break
            // The model reads only so much at once: of a longer text every part is learnt, to its end.
            val parts = FactExtractor.parts(text, PART).ifEmpty { listOf(text) }.map {
                think(it, false) ?: return done.also { keep(it) } }
            index.learnt(text, parts.reduce(FloatArray::plus))
            if (++done % SAVE_EACH == 0) index.save()
        }
        keep(done)
        return done
    }

    private fun keep(done: Int) { if (done > 0) runCatching { index.save() } }

    /** He switched it off: it answers, learns and writes nothing more, also where it is in the middle of it. */
    fun end() { over = true; index.end(); rest(now = true) }

    /**
     * The model takes about 200 MB of memory: it leaves when it was not asked for a while, or when the phone needs the
     * room.
     */
    fun rest(now: Boolean = false) = synchronized(this) { if (now || clock() - used > IDLE) drop() }

    private fun drop() { runCatching { model?.close() }; model = null; asked = null }

    companion object {
        private const val REST = 10 * 60_000L
        private const val IDLE = 5 * 60_000L
        private const val SAVE_EACH = 50
        /** Well inside the 512 pieces the model reads at once, in Arabic too. */
        private const val PART = 1_000
        private const val PREFS = "eagle_meaning"
        private const val ON = "on"
        private const val ANY_NETWORK = "any_network"
        const val DIR = "meaning"
        private val LINE = Executors.newSingleThreadExecutor {
            Thread(it, "eagle-meaning").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
        @Volatile var current: MeaningMemory? = null
            private set

        private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun isOn(context: Context): Boolean = prefs(context).getBoolean(ON, false)
        fun anyNetwork(context: Context): Boolean = prefs(context).getBoolean(ANY_NETWORK, false)
        fun files(context: Context) = MeaningFiles(File(context.noBackupFilesDir, DIR))
        fun index(context: Context) = MeaningIndex(learnt(context))
        private fun learnt(context: Context) = File(File(context.noBackupFilesDir, DIR), "learnt.json")

        /** His choice; switched off, the model and all it learnt leave the phone. */
        fun choose(context: Context, on: Boolean, anyNetwork: Boolean = false) {
            check(prefs(context).edit().putBoolean(ON, on).putBoolean(ANY_NETWORK, anyNetwork).commit()) {
                "choice not saved" }
            if (on) MeaningWorker.plan(context, now = true) else {
                MeaningWorker.cancel(context)
                HybridRetriever.near = null; current?.end(); current = null
                files(context).remove(); listOf("", ".prev").forEach { File(learnt(context).path + it).delete() }
            }
        }

        /** At each start, and when the files have arrived. */
        fun install(context: Context) {
            val app = context.applicationContext
            if (!isOn(app) || current != null) return
            val files = files(app)
            val memory = MeaningMemory(index(app), { if (isOn(app) && files.ready) MeaningModel(
                files.file(MeaningFiles.MODEL), files.file(MeaningFiles.PIECES)) else null },
                { android.os.Looper.myLooper() == android.os.Looper.getMainLooper() })
            current = memory
            HybridRetriever.near = memory
            MeaningWorker.plan(app)
            app.registerComponentCallbacks(object : android.content.ComponentCallbacks2 {
                override fun onTrimMemory(level: Int) { LINE.execute { memory.rest(now = true) } }
                override fun onConfigurationChanged(c: android.content.res.Configuration) = Unit
                @Deprecated("Deprecated in Java") override fun onLowMemory() {
                    LINE.execute { memory.rest(now = true) } }
            })
        }
    }
}
