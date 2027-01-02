package org.ecangi.agent.iaaa.projects

import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectToolsTest {
    @Test fun recordingNeedsTheOwnersWords() {
        assertTrue(PhoneIntents.ownerAsked("project_update", PhoneIntents.Owner("سجّل إنو قررنا نستأجر بزوق")))
        assertTrue(PhoneIntents.ownerAsked("project_update", PhoneIntents.Owner("new project: warehouse study")))
        assertFalse(PhoneIntents.ownerAsked("project_update", PhoneIntents.Owner("شو وضع المشروع؟")))
    }
}
