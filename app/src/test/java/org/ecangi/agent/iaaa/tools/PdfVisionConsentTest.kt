package org.ecangi.agent.iaaa.tools

import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PdfVisionConsentTest {
    @Test fun savedFileApprovalIsBoundAndOnlyForegroundCanAsk() = runBlocking {
        val file = File.createTempFile("pdf-consent-fixture", ".pdf")
        try {
            file.writeBytes(byteArrayOf(1, 3, 5))
            val ui = SessionToolApproval()
            val consent = PdfVisionConsent(ui)
            assertFalse(withContext(PhoneIntents.Owner("Read it") + PhoneIntents.Unattended) {
                consent.approve("fixture.pdf", 3, file)
            })
            assertNull(ui.pending.value)
            for (allow in listOf(false, true)) {
                val result = async(start = CoroutineStart.UNDISPATCHED) {
                    withContext(PhoneIntents.Owner("Read it")) { consent.approve("fixture.pdf", 3, file) }
                }
                val pending = requireNotNull(ui.pending.value)
                assertEquals(PdfVisionConsent.TOOL, pending.tool)
                assertEquals(PdfVisionConsent.SERVICE, pending.target)
                assertEquals("fixture.pdf\n3", pending.preview)
                assertFalse(result.isCompleted)
                ui.decide(pending.id, allow)
                assertEquals(allow, result.await())
                assertNull(ui.pending.value)
            }
        } finally {
            file.delete()
        }
    }
}
