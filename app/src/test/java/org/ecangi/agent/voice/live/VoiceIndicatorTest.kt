package org.ecangi.agent.voice.live

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceIndicatorTest {
    @Test fun stoppedWhenNoSession() = assertEquals("متوقف", VoiceIndicator.label(false, "", false))
    @Test fun listensWhenIdle() = assertEquals("يستمع", VoiceIndicator.label(true, "", false))
    @Test fun workingWhileATaskRuns() = assertEquals("يعمل على مهمتك", VoiceIndicator.label(true, "مهمة قيد التنفيذ", false))
    @Test fun waitingWinsOverWorking() = assertEquals("بانتظار موافقتك", VoiceIndicator.label(true, "مهمة قيد التنفيذ؛ مهمة تنتظر", true))
}
