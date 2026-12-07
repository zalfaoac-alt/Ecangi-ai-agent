package org.ecangi.agent.iaaa

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C4 multilingual matrix for exact owner authorization (ActionPolicy.ownPayload, the production comparison behind RunPolicy).
 * Owner's exact words in a language must save; a changed subject, number, negation or unspaced-script difference must not.
 * Unspaced scripts (Chinese, Japanese) only match identical runs, so any doubt falls back to explicit approval.
 * Trigger phrases are recognised for English, Arabic and French only; other languages always use explicit approval.
 */
class MultilingualAuthorizationTest {
    private fun exact(question: String, key: String, value: String) =
        ActionPolicy.ownPayload(question, JSONObject().put("key", key).put("value", value))

    @Test fun ownersExactWordsInSpacedLanguagesAreAccepted() {
        assertTrue("en", exact("Remember that my car is blue", "car", "my car is blue"))
        assertTrue("es", exact("Recuerda que mi coche es azul", "coche", "mi coche es azul"))
        assertTrue("de", exact("Merk dir, dass mein Auto blau ist", "Auto", "mein Auto blau ist"))
        assertTrue("ru", exact("Запомни, что моя машина синяя", "машина", "моя машина синяя"))
        assertTrue("hi", exact("याद रखो मेरी कार नीली है", "कार", "मेरी कार नीली है"))
        assertTrue("arabizi", exact("dakkir innu sayyarti zarka", "sayyarti", "sayyarti zarka"))
        assertTrue("it", exact("Ricorda che la mia macchina è blu", "macchina", "la mia macchina è blu"))
        assertTrue("tr", exact("Hatırla, arabam mavi", "arabam", "arabam mavi"))
        assertTrue("fa", exact("یادت باشد ماشینم آبی است", "ماشینم", "ماشینم آبی است"))
        assertTrue("fr", exact("Retiens que ma voiture est bleue", "voiture", "sa voiture est bleue"))
        assertTrue("mixed", exact("Remember que mi car is blue", "car", "mi car is blue"))
    }

    @Test fun localisedDigitsOfAnyScriptAreTheSameNumber() {
        assertTrue(exact("Remember the meeting is at ٩", "meeting", "meeting at 9"))
        assertFalse("a different localised digit is a different number", exact("Remember the meeting is at ٧", "meeting", "meeting at 9"))
    }

    @Test fun aNegationInAnyListedLanguageIsNeverDropped() {
        assertFalse("en", exact("Remember that my car is not blue", "car", "my car is blue"))
        assertFalse("de", exact("Merk dir, dass mein Auto nicht blau ist", "Auto", "mein Auto blau ist"))
        assertFalse("tr", exact("Hatırla, arabam mavi değil", "arabam", "arabam mavi"))
        assertFalse("ru", exact("Запомни, что моя машина не синяя", "машина", "моя машина синяя"))
        assertFalse("hi", exact("याद रखो मेरी कार नीली नहीं है", "कार", "मेरी कार नीली है"))
        assertFalse("fa", exact("یادت باشد ماشینم آبی نیست", "ماشینم", "ماشینم آبی است"))
        assertFalse("es", exact("Recuerda que mi coche no es azul", "coche", "mi coche es azul"))
        assertFalse("arabizi", exact("dakkir innu sayyarti mish zarka", "sayyarti", "sayyarti zarka"))
        assertFalse("mixed", exact("Remember mi car is not blue", "car", "mi car is blue"))
    }

    @Test fun aChangedSubjectOrNumberIsNeverAccepted() {
        assertFalse(exact("Remember the meeting is at 7", "meeting", "meeting at 9"))
        assertFalse("the subject changed", exact("Remember that my bike is red", "car", "my car is red"))
    }

    @Test fun unspacedScriptsAreSavedWhenTheOwnersWordsAppearAndNegationsMatch() {
        assertTrue("zh", exact("记住我的车是蓝色的", "车", "我的车是蓝色的"))
        assertTrue("ja", exact("覚えて、私の車は青い", "車", "私の車は青い"))
        assertFalse("zh negation dropped", exact("记住我的车不是蓝色的", "车", "我的车是蓝色的"))
        assertFalse("ja negation dropped", exact("覚えて、私の車は青くない", "車", "私の車は青い"))
        assertFalse("zh changed meaning", exact("记住我的车是红色的", "车", "我的车是蓝色的"))
    }
}
