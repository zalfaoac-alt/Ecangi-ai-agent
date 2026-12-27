package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Test

class StopNoticeTest {
    @Test fun theNoticeFollowsTheLanguageOfTheRequest() {
        assertEquals("تم إيقاف الطلب.", StopNotice.forStop(false, "ما هو الطقس اليوم؟"))
        assertEquals("Request stopped.", StopNotice.forStop(false, "What is the weather today?"))
        assertEquals("Demande arrêtée.", StopNotice.forStop(false, "Quel temps fait-il aujourd'hui, s'il vous plaît ?"))
    }

    @Test fun aStoppedServiceSaysHowToContinue() {
        assertEquals("الخدمة موقوفة. فعّلها ثم أعد المحاولة.", StopNotice.forStop(true, "ما هو الطقس اليوم؟"))
        assertEquals("The service is stopped. Turn it on, then try again.",
            StopNotice.forStop(true, "What is the weather today?"))
        assertEquals("Le service est arrêté. Activez-le puis réessayez.",
            StopNotice.forStop(true, "Quel temps fait-il aujourd'hui, s'il vous plaît ?"))
    }
}
