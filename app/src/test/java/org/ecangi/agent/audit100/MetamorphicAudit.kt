package org.ecangi.agent.audit100
import org.ecangi.agent.iaaa.Formats
import org.ecangi.agent.iaaa.cite.NumberDirection
import org.ecangi.agent.cleanv2.AttachmentKinds
import org.ecangi.agent.cleanv2.FilePickerHelper
import org.ecangi.agent.cleanv2.voice.VoiceText
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.cleanv2.components.HealthWords
import org.ecangi.agent.iaaa.diag.Service
import org.ecangi.agent.iaaa.diag.ServiceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
class MetamorphicAudit {
    @Test fun a021EquivalentNumericGlyphsRetainTheirMeaningAndDirection() {
        val probes=listOf("+961 3 123 456","+٩٦١ ٣ ١٢٣ ٤٥٦","١٢٫٥٪","١٬٢٥٠٫٥٠€")
        val violations=probes.filter { NumberDirection.keep("رقم $it الآن")!="رقم \u2066$it\u2069 الآن" }
        println("numeric direction violations="+violations.size)
        assertTrue(violations.isEmpty())
    }
    @Test fun a021ArabicSeparatorsFollowTheChosenStyleWithoutChangingDigits() {
        assertEquals("السعر ١.٢٥٠,٥٠",Formats.show("السعر ١٬٢٥٠٫٥٠",Formats.Style(numbers=Formats.Numbers.COMMA)))
    }
    @Test fun a022LongFilenameMustNotSplitAUnicodeCharacter() {
        val name=AttachmentKinds.named("a".repeat(115)+"😀tail.pdf",null)!!
        assertTrue(name.endsWith(".pdf"));assertEquals(name,String(name.toByteArray(Charsets.UTF_8),Charsets.UTF_8))
    }
    @Test fun a022PathAdmissionAndReaderAgreeAboutInvisibleControlCharacters() {
        assertNull(FilePickerHelper.safeFileName("ordinary\u007f.pdf"))
        assertNull(FilePickerHelper.safeFileName("ordinary\u202e.pdf"))
        assertEquals("تقرير-é.pdf",FilePickerHelper.safeFileName("تقرير-é.pdf"))
    }
    @Test fun a023RegionTagsAreEquivalentToBaseLanguages() {
        assertEquals(VoiceText.recognitionTag("ar"),VoiceText.recognitionTag("ar-LB"))
        assertEquals(VoiceText.recognitionTag("fr"),VoiceText.recognitionTag("fr-CA"))
    }
    @Test fun a023NumeralsAreNotSpokenLanguageEvidence() {
        assertEquals("en",VoiceText.speechTag("١٢٣٤٥٦٧٨٩٠ test","en"))
        assertEquals("ar",VoiceText.speechTag("أهلا وسهلا","en"))
    }
    @Test fun a024LocalDigitVariantsIdentifyTheSamePhoneAndTime() {
        assertEquals(PhoneIntents.internationalDigits("03 123 456"),PhoneIntents.internationalDigits("٠٣ ١٢٣ ٤٥٦"))
        assertEquals(PhoneIntents.timeOfDay("09:30"),PhoneIntents.timeOfDay("۰۹:۳۰"))
    }
    @Test fun a024LettersCannotBeSilentlyDiscardedFromARecipient() {
        assertNull(PhoneIntents.internationalDigits("ABC 03 123456"))
    }
    @Test fun a025HealthLanguageDoesNotTurnLastObservationIntoCurrentProof() {
        val l=Locale.getDefault()
        try {
            val service=ServiceState(Service(Service.Kind.MODEL,"Fixture"),1000)
            for((tag,text) in mapOf("ar" to "عند آخر استخدام","en" to "when last used","fr" to "lors de la dernière utilisation")){
                Locale.setDefault(Locale.forLanguageTag(tag));assertTrue(
                    tag,HealthWords.service(service).contains(text,ignoreCase=true))
            }
        } finally {Locale.setDefault(l)}
    }
}
