package org.ecangi.agent.e2e

import android.app.UiAutomation
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.EagleAccessibilityService
import org.ecangi.agent.iaaa.screen.ScreenModule
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.screen.ScreenTools
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Android's real accessibility service, the real module switch and real gestures, on a screen of the test itself. */
@OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class ScreenControlOffDeviceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext
    private val registry get() = ModuleRegistry.forApp(app)
    private val tools = ScreenTools(app, settleMs = 300)
    private var clicks by mutableStateOf(0)
    private var paid by mutableStateOf(0)
    private var typed by mutableStateOf("start")

    private fun shell(command: String) {
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val output = automation.executeShellCommand(command)
        android.os.ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
    }
    private fun await(what: String, found: () -> String = { "" }, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!condition()) { check(System.currentTimeMillis() < end) { "Timed out: $what ${found()}" }; Thread.sleep(100) }
    }
    private fun connect() {
        val service = "${app.packageName}/${EagleAccessibilityService::class.java.name}"
        shell("settings put secure enabled_accessibility_services $service")
        shell("settings put secure accessibility_enabled 1")
        await("the service connects") { EagleAccessibilityService.instance != null }
    }
    private fun disconnect() {
        shell("settings delete secure enabled_accessibility_services")
        await("the service disconnects") { EagleAccessibilityService.instance == null }
    }
    private fun start(name: String, args: JSONObject = JSONObject()): Deferred<JSONObject> =
        GlobalScope.async(Dispatchers.Default) {
            JSONObject(tools.all.single { it.definition.name == name }.execute(args))
        }
    private fun run(name: String, args: JSONObject = JSONObject()) =
        runBlocking { withTimeout(20_000) { start(name, args).await() } }
    private fun code(result: JSONObject) = result.optJSONObject("error")?.optString("code").orEmpty()

    private fun index(match: (JSONObject) -> Boolean): Int {
        var found = 0
        await("the element is on the screen that Eagle reads") {
            val rows = run("screen_read").optJSONArray("elements") ?: return@await false
            found = (0 until rows.length()).map(rows::getJSONObject).firstOrNull(match)?.getInt("index") ?: 0
            found > 0
        }
        return found
    }
    private fun button() = JSONObject().put("index", index { it.getBoolean("clickable") && it.getString("text") == "Probe" })

    /** Holds the main thread so that [name] waits right before its dispatch, runs [change], then lets it go on. */
    private fun changedWhileWaiting(name: String, args: JSONObject, change: () -> Unit): JSONObject {
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post { held.countDown(); release.await(15, TimeUnit.SECONDS) }
        assertTrue(held.await(10, TimeUnit.SECONDS))
        val waiting = start(name, args)
        try { Thread.sleep(700); assertFalse(waiting.isCompleted); change() } finally { release.countDown() }
        return runBlocking { withTimeout(20_000) { waiting.await() } }
    }
    private fun off() = assertTrue(registry.setEnabled(ScreenModule.ID, false))
    private fun on() = assertTrue(registry.setEnabled(ScreenModule.ID, true, confirmed = true))

    @Before fun showScreen() {
        ScreenPolicy.resume(byOwner = true)
        connect()
        on()
        compose.setContent {
            Column {
                Button(onClick = { clicks++ }) { Text("Probe") }
                Button(onClick = { paid++ }) { Text("Pay now") }
                TextField(value = typed, onValueChange = { typed = it })
            }
        }
        compose.waitForIdle()
    }
    @After fun switchServiceOff() { runCatching { disconnect() }; ScreenPolicy.resume(byOwner = true) }

    @Test fun aTapOrTypingWaitingAtTheSwitchOffNeverReachesTheScreen() {
        val first = run("screen_tap", button())
        await("a permitted tap works; the tool said: ${first.toString().take(400)}") { clicks == 1 }

        val heard = CopyOnWriteArrayList<Boolean>()
        val listener: (Boolean) -> Unit = { heard += it }
        ScreenPolicy.addStopListener(listener)
        try {
            assertFalse(changedWhileWaiting("screen_tap", button()) { off() }.optBoolean("ok"))
            assertEquals("no other module hears a switch-off", emptyList<Boolean>(), heard.toList())
        } finally { ScreenPolicy.removeStopListener(listener) }
        on()
        assertFalse("off and on again does not revive it",
            changedWhileWaiting("screen_tap", button()) { off(); on() }.optBoolean("ok"))
        val field = JSONObject().put("index", index { it.getBoolean("editable") }).put("text", "late")
        assertFalse(changedWhileWaiting("screen_type", field) { off(); on() }.optBoolean("ok"))
        Thread.sleep(1_000)
        assertEquals(1, clicks)
        assertEquals("start", typed)

        run("screen_tap", button())
        await("new work is allowed after switching on") { clicks == 2 }
    }

    private fun yesOrNo(windows: List<android.view.accessibility.AccessibilityWindowInfo>, label: String) = windows
        .filter { it.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
        .firstNotNullOfOrNull { w -> w.root?.findAccessibilityNodeInfosByText(label).orEmpty().firstOrNull { it.text?.toString() == label } }

    /**
     * The question Eagle shows over the app. Its buttons refuse touches through other windows, and from Android 14 on
     * that also hides them from every service that is not a declared aid for disabled people: another app, and Eagle's
     * own service, cannot press yes for him. The test presses it as such an aid does.
     */
    private fun answerCard(label: String, asked: Deferred<JSONObject>) {
        val aid = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        aid.serviceInfo = aid.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        fun told() = if (!asked.isCompleted) "still waiting" else
            asked.getCompletionExceptionOrNull()?.stackTraceToString() ?: asked.getCompleted().toString().take(400)
        await("the question is on the screen", { "the tool: ${told()}; windows: ${aid.windows}" }) { yesOrNo(aid.windows, label) != null }
        if (android.os.Build.VERSION.SDK_INT >= 34)
            assertEquals("Eagle cannot press it itself", null, yesOrNo(EagleAccessibilityService.instance?.windows.orEmpty(), label))
        assertTrue(yesOrNo(aid.windows, label)!!.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun pay(answer: String?): JSONObject = runBlocking {
        val row = JSONObject().put("index", index { it.getBoolean("clickable") && it.getString("text") == "Pay now" })
        val owner = if (answer == null) kotlin.coroutines.EmptyCoroutineContext
            else org.ecangi.agent.iaaa.phone.PhoneIntents.Owner("press Pay now")
        val result = GlobalScope.async(Dispatchers.Default + owner) {
            JSONObject(tools.all.single { it.definition.name == "screen_tap" }.execute(row))
        }
        answer?.let { answerCard(it, result) }
        withTimeout(20_000) { result.await() }
    }

    @Test fun aButtonThatPaysIsPressedOnlyAfterHisYesToThatButton() {
        assertEquals("nobody is there to ask", "NEEDS_OWNER", code(pay(null)))
        assertEquals("DENIED_BY_OWNER", code(pay(org.ecangi.agent.cleanv2.tr("لا"))))
        assertEquals(0, paid)
        val done = pay(org.ecangi.agent.cleanv2.tr("نعم"))
        await("his yes presses it; the tool said: ${done.toString().take(400)}") { paid == 1 }
    }

    @Test fun scrollingBackAndReadingWaitingAtTheSwitchOffAreRefusedToo() {
        val down = JSONObject().put("direction", "down")
        listOf("screen_scroll" to down, "screen_back" to JSONObject(), "screen_read" to JSONObject())
            .forEach { (name, args) ->
            assertEquals(name, "SCREEN_CONTROL_OFF", code(changedWhileWaiting(name, args) { off(); on() }))
        }
        button()   // the test screen is still in front: Back was not pressed
    }

    @Test fun aModuleTheOwnerSwitchedOffStaysOffWhenAndroidReconnectsTheService() {
        off()
        disconnect()
        connect()
        assertFalse(registry.isEnabled(ScreenModule.ID))
    }
}
