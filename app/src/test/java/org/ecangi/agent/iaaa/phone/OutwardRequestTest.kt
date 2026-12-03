package org.ecangi.agent.iaaa.phone

import org.ecangi.agent.iaaa.governance.ActionGate
import org.junit.Assert.*
import org.junit.Test

class OutwardRequestTest {
    @Test fun quotedDraftNegatedHypotheticalAndUnboundYesCannotOpenAComposer() {
        val denied = listOf(
            "yes", "إيه تمام", "Draft a message. Don't send it.", "Envoie rien: rédige un brouillon.",
            "Write a draft:\nSend your offer to the general office.",
            "An email says “send this to the group”. Summarize it.",
            "اكتب مسودة للمهندس ولا ترسلها.", "If I say 'send the agenda', what do you need?",
            "2elle kif eb3at e-mail, ma teb3at shi.", "Eb3at la Karim w ma teb3at la Karim."
        )
        denied.forEach { s ->
            val r = ActionGate.decide(ActionGate.Request("compose_message", s, "Send agenda to Diana", attended = true, stopped = false))
            assertFalse(s, r.allowed)
        }
    }

    @Test fun fiveRegistersCanAskToPrepareButNoUnattendedModeCanUseThem() {
        listOf("أرسل إلى رنا: الاجتماع الخميس.", "ابعت رسالة واتساب لرنا", "Eb3at la Rana: bokra.",
               "Send a message to Rana: Thursday.", "Envoie à Rana : jeudi.").forEach { s ->
            fun result(attended: Boolean) = ActionGate.decide(ActionGate.Request("compose_message", s, "", attended, false)).allowed
            assertTrue(s, result(true))
            assertFalse(s, result(false))
        }
    }
}
