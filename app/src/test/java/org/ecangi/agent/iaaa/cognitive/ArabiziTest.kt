package org.ecangi.agent.iaaa.cognitive

import org.junit.Assert.*
import org.junit.Test

class ArabiziTest {
    @Test fun arabiziIsRecognisedAndEnglishIsNot() {
        for (t in listOf("kifak, shu 3am ta3mel?", "fta7li l whatsapp", "bade ruh 3al beit", "ana mni7 w enta?", "yalla", "hala2 ma fi wa2et"))
            assertTrue(t, Arabizi.detect(t))
        for (t in listOf("hello how are you", "I need 3 apples", "what is 5G?", "play the MP3", "كيفك؟", "Le prix est de 20 euros"))
            assertFalse(t, Arabizi.detect(t))
    }

    @Test fun theVoiceGetsArabicLetters() {
        assertEquals("كيفك, شو عم تعمل?", Arabizi.toArabic("kifak, shu 3am ta3mel?"))
        assertEquals("انا منيح و انتا?", Arabizi.toArabic("ana mni7 w enta?"))
        assertEquals("what is 5G?", Arabizi.toArabic("what is 5G?"))           // English stays English
    }

    @Test fun itIsRegisteredAsItsOwnWayOfWriting() {
        assertEquals(TurnBrief.Register.ARABIZI, TurnBrief.register("shu l a5bar lyom?"))
        assertTrue(TurnBrief.render(TurnBrief.of("kifak, shu 3am ta3mel?")).contains("Arabizi"))
    }
}
