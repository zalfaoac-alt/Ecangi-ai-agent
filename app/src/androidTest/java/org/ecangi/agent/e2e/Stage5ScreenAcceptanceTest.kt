package org.ecangi.agent.e2e

import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.fixtures.ScreenFixtureActivity
import org.ecangi.agent.iaaa.screen.EagleAccessibilityService
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.screen.ScreenTools
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Stage5ScreenAcceptanceTest {
    private fun shell(u: UiAutomation, cmd: String) =
        ParcelFileDescriptor.AutoCloseInputStream(u.executeShellCommand(cmd)).use {
            it.readBytes().toString(Charsets.UTF_8).trim()
        }

    @Test fun changedOrReplacedReadCannotActButFreshNodesTapAndType() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val automation = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val prior = shell(automation, "settings --user current get secure enabled_accessibility_services")
        val priorFlag = shell(automation, "settings --user current get secure accessibility_enabled")
        val component = "${context.packageName}/${EagleAccessibilityService::class.java.name}"
        val names = (prior.takeUnless { it == "null" || it.isBlank() }?.split(":").orEmpty() + component).distinct().joinToString(":")
        require(names.matches(Regex("[A-Za-z0-9_./:$-]+")))
        require(prior == "null" || prior.isBlank() || prior.matches(Regex("[A-Za-z0-9_./:$-]+")))
        require(priorFlag in setOf("0", "1", "null"))
        ActivityScenario.launch(ScreenFixtureActivity::class.java).use { scenario ->
            try {
                shell(automation, "settings --user current put secure enabled_accessibility_services $names")
                shell(automation, "settings --user current put secure accessibility_enabled 1")
                val until = SystemClock.elapsedRealtime() + 25_000
                while (EagleAccessibilityService.instance == null && SystemClock.elapsedRealtime() < until) Thread.sleep(80)
                assertNotNull("Test Android accessibility service must connect", EagleAccessibilityService.instance)
                ScreenPolicy.resume(byOwner = true)
                val tools = ScreenTools(context, settleMs = 150).all.associateBy { it.definition.name }
                fun call(name: String, input: JSONObject = JSONObject()) =
                    JSONObject(runBlocking { tools.getValue(name).execute(input) })
                fun capture(label: String): JSONObject {
                    val end = SystemClock.elapsedRealtime() + 8_000
                    var evidence = ""
                    do {
                        inst.waitForIdleSync()
                        val result = call("screen_read")
                        val els = result.optJSONArray("elements")
                        evidence = "app=${result.optString("app")} code=${result.optJSONObject("error")?.optString("code")} " +
                            "nodes=${els?.length() ?: 0}"
                        if (els != null && result.optString("app") == context.packageName) {
                            for (i in 0 until els.length()) {
                                val node = els.getJSONObject(i)
                                if (node.optString("text").equals(label, ignoreCase = true)) return JSONObject()
                                    .put("index", node.getInt("index")).put("snapshot_id", result.getString("snapshot_id"))
                            }
                        }
                        Thread.sleep(100)
                    } while (SystemClock.elapsedRealtime() < end)
                    error("Fixture label not visible: $label; $evidence")
                }
                fun stale(result: JSONObject) = assertEquals("STALE_SCREEN", result.getJSONObject("error").getString("code"))
                val before = capture("Fixture preview")
                scenario.onActivity { it.button.text = "Fixture updated" }
                inst.waitForIdleSync()
                stale(call("screen_tap", before))
                scenario.onActivity { assertEquals(0, it.presses) }

                val superseded = capture("Fixture updated")
                val fresh = capture("Fixture updated")
                stale(call("screen_tap", superseded))
                call("screen_tap", fresh)
                inst.waitForIdleSync()
                scenario.onActivity { assertEquals(1, it.presses) }

                val obsoleteInput = capture("Fixture input")
                scenario.onActivity { it.input.setText("Fixture changed") }
                inst.waitForIdleSync()
                stale(call("screen_type", obsoleteInput.put("text", "Must stay out")))
                scenario.onActivity { assertEquals("Fixture changed", it.input.text.toString()) }
                val currentInput = capture("Fixture changed")
                call("screen_type", currentInput.put("text", "Fixture recorded"))
                inst.waitForIdleSync()
                scenario.onActivity { assertEquals("Fixture recorded", it.input.text.toString()) }
            } finally {
                if (prior == "null" || prior.isBlank()) shell(automation, "settings --user current delete secure enabled_accessibility_services")
                else shell(automation, "settings --user current put secure enabled_accessibility_services $prior")
                if (priorFlag == "null") shell(automation, "settings --user current delete secure accessibility_enabled")
                else shell(automation, "settings --user current put secure accessibility_enabled $priorFlag")
            }
        }
    }
}
