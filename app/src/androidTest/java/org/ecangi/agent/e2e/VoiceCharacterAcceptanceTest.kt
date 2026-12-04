package org.ecangi.agent.e2e

import android.view.View
import android.view.ViewGroup
import android.widget.Spinner
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.voice.live.AvatarChoice
import org.ecangi.agent.voice.live.LiveVoiceService
import org.ecangi.agent.voice.live.MainActivity
import org.ecangi.agent.voice.live.VoiceAvatarSettings
import org.ecangi.agent.voice.live.VoiceAvatarView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceCharacterAcceptanceTest {
    @Test fun voicePickerChangesTheLocalAvatarWithoutStartingMic() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val choice = VoiceAvatarSettings.choice(context)
        val preset = VoiceAvatarSettings.voiceIndex(context)
        try {
            VoiceAvatarSettings.choice(context, AvatarChoice.AUTO)
            VoiceAvatarSettings.voiceIndex(context, 0)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val views = views(activity.window.decorView).toList()
                    assertTrue(views.filterIsInstance<VoiceAvatarView>().single().contentDescription.startsWith("ميشكا"))
                    val voice = views.filterIsInstance<Spinner>().single {
                        it.adapter.count > 3 && it.adapter.getItem(3).toString().contains("Charon")
                    }
                    voice.setSelection(3)
                }
                // A spinner dispatches onItemSelected during the next layout.
                repeat(5) {
                    instrumentation.waitForIdleSync()
                    if (VoiceAvatarSettings.voiceIndex(context) != 3) android.os.SystemClock.sleep(40)
                }
                scenario.onActivity { activity ->
                    val avatar = views(activity.window.decorView).filterIsInstance<VoiceAvatarView>().single()
                    assertTrue(avatar.contentDescription.startsWith("ليو"))
                    assertTrue(avatar.contentDescription.contains("متوقفة"))
                    assertFalse(LiveVoiceService.state.value.active)
                    VoiceAvatarSettings.choice(activity, AvatarChoice.MISHKA)
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    assertTrue(views(activity.window.decorView).filterIsInstance<VoiceAvatarView>()
                        .single().contentDescription.startsWith("ميشكا"))
                }
            }
        } finally {
            VoiceAvatarSettings.choice(context, choice)
            VoiceAvatarSettings.voiceIndex(context, preset)
        }
    }

    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(views(view.getChildAt(i)))
    }
}
