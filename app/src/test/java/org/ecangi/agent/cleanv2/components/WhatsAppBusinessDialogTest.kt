package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppBusinessDialogTest {
    private fun label(code: String, lang: String = "ar"): String {
        val id = whatsAppSendStatus(code)
        val name = R.string::class.java.fields.single {
            it.type == Int::class.javaPrimitiveType && it.getInt(null) == id }.name
        val dir = if (lang == "en") "values" else "values-$lang"
        val suffix = "src/main/res/$dir/strings.xml"
        val file = listOf(java.io.File(suffix), java.io.File("app/$suffix")).first { it.isFile }
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val values = doc.getElementsByTagName("string")
        return (0 until values.length).map { values.item(it) }.single {
            it.attributes.getNamedItem("name").nodeValue == name
        }.textContent
    }

    @Test fun providerAcceptanceIsNotShownAsDelivery() {
        assertTrue(label("accepted").contains("لم يُتحقّق"))
        assertTrue(label("outcome_unknown").contains("غير مؤكدة"))
        assertFalse(label("outcome_unknown").contains("قبل واتساب"))
    }

    @Test fun staleConversationRequiresNewReviewInsteadOfReportingAnUnknownSend() {
        val text = label("stale_conversation")
        assertTrue(text.contains("لم يُرسل"))
        assertTrue(text.contains("أعد قراءة"))
    }

    @Test fun signedDeliveryAndFailureHaveDistinctLabels() {
        assertTrue(label("delivered").contains("أكّد واتساب تسليم"))
        assertTrue(label("read").contains("قراءة"))
        assertTrue(label("failed").contains("فشل"))
        assertTrue(label("sent").contains("لم يتأكد"))
    }

    @Test fun frenchPreservesDeliveryAndUnknownSemantics() {
        assertEquals("WhatsApp a accepté le message. La livraison n’est pas encore vérifiée.", label("accepted", "fr"))
        assertTrue(label("delivered", "fr").contains("confirmé la livraison"))
        assertTrue(label("read", "fr").contains("confirmé la lecture"))
        assertTrue(label("outcome_unknown", "fr").contains("aucun nouvel envoi automatique"))
        assertTrue(label("stale_conversation", "fr").contains("rien n’a été envoyé"))
        assertFalse(label("outcome_unknown", "fr").contains("livraison"))
    }
}
