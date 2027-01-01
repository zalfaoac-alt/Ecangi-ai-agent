package org.ecangi.agent.e2e

import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.BackgroundTaskNotifier
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.deepmemory.PhonePlace
import org.ecangi.agent.iaaa.deepmemory.RecoveryCode
import org.ecangi.agent.iaaa.deepmemory.RecoveryKeyring
import org.ecangi.agent.iaaa.library.LibraryBackup
import org.ecangi.agent.iaaa.library.ResearchLibrary
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.progress.WorkLog
import org.ecangi.agent.iaaa.progress.WorkOrderReceiver
import org.ecangi.agent.iaaa.progress.WorkReporter
import org.ecangi.agent.iaaa.schedule.ScheduleModule
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.watch.WatchStore
import org.ecangi.agent.iaaa.watch.WatchWorker
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The three engines of phase 2 along their real path on Android: the worker, the phone's own key, the stores and the
 * notices. Only the model and the web page are made up.
 */
@RunWith(AndroidJUnit4::class)
class EnginesJourneyDeviceTest : InstrumentationBase() {
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private var page = FakeReadWebTool.URL_A
    private var asked = 0

    private fun notices(): List<String> = app.getSystemService(NotificationManager::class.java).activeNotifications
        .map { it.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty() }

    private fun waitFor(what: String, ready: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + WAIT
        while (!ready()) { check(SystemClock.elapsedRealtime() < end) { "$what; notices: ${notices()}" }; SystemClock.sleep(POLL) }
    }

    /** Reads the page, answers from it, and compares the two states as a model would. */
    private val model = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            asked++
            val all = (0 until messages.length()).map { messages.getJSONObject(it) }
            val units = if (page == FakeReadWebTool.URL_A) 500 else 450
            val text = if (page == FakeReadWebTool.URL_A) FakeReadWebTool.TEXT_A else FakeReadWebTool.TEXT_B
            if (all.first().optString("content").startsWith("Compare how a watched subject"))
                return ModelTurn(JSONObject().put("found", true).put("state", "$units units").put("value", units).put("unit", "units")
                    .put("evidence", text).put("changed", true).put("tell", true).put("news", "It stands at $units units.").toString(), finishReason = "stop")
            if (all.none { it.optString("role") == "tool" } && tools.toString().contains("read_web_page"))
                return ModelTurn(null, toolCalls = listOf(NativeToolCall("look", "read_web_page", JSONObject().put("url", page).toString())),
                    finishReason = "tool_calls")
            return ModelTurn(JSONObject().put("mode", "chat").put("answer", text).put("citations", JSONArray()).toString(), finishReason = "stop")
        }
    }

    private fun look() = runBlocking {
        assertEquals(ListenableWorker.Result.success(), TestListenableWorkerBuilder<WatchWorker>(app).build().doWork())
    }

    @Test fun aWatchedSubjectIsReadToldKeptInTheLibraryAndEndsInTime() = runBlocking<Unit> {
        val registry = ModuleRegistry.forApp(app)
        val was = registry.isEnabled(ScheduleModule.ID)
        ScreenPolicy.resume(byOwner = true)
        ModelProviderFactory.modelOverride = { model }
        ModelProviderFactory.readWebToolOverride = { FakeReadWebTool(it) }
        val store = WatchStore.of(app)
        assertTrue(registry.setEnabled(ScheduleModule.ID, true))
        val watch = store.add("units of the sample ${UUID.randomUUID()}", "", 60, 0, 1)
        val library = ResearchLibrary.of(app)
        try {
            look()
            assertEquals(500.0, store.get(watch.id)?.known?.value)
            waitFor("the first state is told") { notices().any { "500 units" in it } }
            page = FakeReadWebTool.URL_B
            store.update(watch.id) { it.copy(nextAt = 1) }
            look()
            waitFor("the change is told") { notices().any { "450 units" in it } }
            assertEquals(listOf(500.0, 450.0), store.get(watch.id)?.history?.map { it.value })
            val kept = checkNotNull(library.whole("watch-" + watch.id)) { "the look was not kept" }
            assertTrue(kept.second.any { it.text == FakeReadWebTool.TEXT_B })
            assertFalse("sealed on the phone", File(app.filesDir, "${ResearchLibrary.FOLDER}/watch-${watch.id}.pages.json").readText().contains("independent report"))
            comesBack(library, "watch-" + watch.id)
            // Android woke Eagle after his end: nothing is asked any more, and the watch rests.
            store.update(watch.id) { it.copy(nextAt = 1, until = 2) }
            val before = asked
            look()
            assertEquals(before, asked)
            assertEquals(false, store.get(watch.id)?.on)
        } finally {
            store.remove(watch.id)
            library.trash(setOf("watch-" + watch.id)); library.erase(setOf("watch-" + watch.id))
            registry.setEnabled(ScheduleModule.ID, was)
        }
    }

    /** The copy of the real library, opened as a new phone would: with the code alone. */
    private fun comesBack(library: ResearchLibrary, id: String) {
        val code = RecoveryCode.create()
        val rings = RecoveryKeyring(object : RecoveryKeyring.Saved {
            private var text: String? = null
            override fun read() = text
            override fun write(text: String) = true.also { this.text = text }
            override fun earlier() = null
        }) { javax.crypto.spec.SecretKeySpec(ByteArray(KEY) { 3 }, "AES") }.also { it.set(Credential.CODE_ONE, code.toCharArray()) }
        val root = File(app.cacheDir, "library-journey-${UUID.randomUUID()}")
        try {
            val place = PhonePlace(File(root, "copy"))
            LibraryBackup.assign(library)
            assertTrue(LibraryBackup.write(library, checkNotNull(rings.state()), place).whole)
            val fresh = ResearchLibrary(File(root, "fresh"))
            val back = LibraryBackup.restore(fresh, LibraryBackup.read(place, code.toCharArray()))
            assertFalse(back.partial)
            assertEquals(library.whole(id), fresh.whole(id))
        } finally { root.deleteRecursively() }
    }

    @Test fun hisOrderFromTheNoticeReachesTheWorkWholeAndIsAnswered() {
        val store = BackgroundTaskStore(app.filesDir)
        val task = store.create(listOf("a long work"))
        checkNotNull(store.begin(task.id, "journey"))
        val words = "only what was published in Beirut ".repeat(200).trim()
        val intent = Intent(app, WorkOrderReceiver::class.java).setAction(WorkOrderReceiver.CHANGE)
            .putExtra(BackgroundTaskNotifier.EXTRA_TASK_ID, task.id)
        RemoteInput.addResultsToIntent(arrayOf(RemoteInput.Builder(WorkOrderReceiver.WORDS).build()), intent,
            Bundle().apply { putCharSequence(WorkOrderReceiver.WORDS, words) })
        try {
            app.sendBroadcast(intent)
            waitFor("the order is kept") { WorkLog.of(app, task.id).state().orders.isNotEmpty() }
            assertEquals(words, WorkLog.of(app, task.id).state().orders.single().words)
            val answer = org.ecangi.agent.cleanv2.tr("وصل طلبك. أغيّر الاتجاه بعد الخطوة الجارية.")
            waitFor("he is answered") { notices().any { answer in it } }
            assertTrue(store.cancel(task.id))
            WorkReporter.settle(app, task.id, store.get(task.id))
            waitFor("word of ended work goes") { notices().none { answer in it } }
            assertFalse("ended work takes no order", WorkLog.of(app, task.id).order(WorkLog.Wish.FINISH))
        } finally { store.delete(task.id); WorkLog.erase(app.noBackupFilesDir, task.id) }
    }

    private companion object {
        const val WAIT = 15_000L
        const val POLL = 100L
        const val KEY = 32
    }
}
