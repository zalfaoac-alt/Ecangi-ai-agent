package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerLanguageTest {
    @Test fun englishMemoryReplyNeedsCorrection() {
        assertEquals("Rewrite the whole answer in English. Keep citation numbers and quotes unchanged.",
            AnswerLanguage.correction("Remember that my son's name is Sami.", "تم الحفظ: اسم ابنك Sami"))
    }

    @Test fun arabicQuestionNeedsArabicAnswer() {
        assertEquals("Rewrite the whole answer in Arabic. Keep citation numbers and quotes unchanged.",
            AnswerLanguage.correction("ما هي عاصمة لبنان؟", "The capital is Beirut."))
        assertNull(AnswerLanguage.correction("ما هي عاصمة لبنان؟", "العاصمة هي بيروت."))
    }

    @Test fun frenchQuestionNeedsFrenchCorrectionForArabic() {
        assertEquals("Rewrite the whole answer in French. Keep citation numbers and quotes unchanged.",
            AnswerLanguage.correction("Quelle est la capitale du Liban ?", "العاصمة هي بيروت."))
        assertNull(AnswerLanguage.correction("Quelle est la capitale du Liban ?", "La capitale est Beyrouth."))
    }

    @Test fun exactThresholdsAndNumbers() {
        assertNull(AnswerLanguage.correction("What is this?", "abc def g ابج"))
        assertNull(AnswerLanguage.correction("ما هذا؟", "abc ابج"))
        assertNull(AnswerLanguage.correction("ما هذا؟", "123"))
        assertNotNull(AnswerLanguage.correction("What is this?", "abcdef ابجد"))
        assertNotNull(AnswerLanguage.correction("ما هذا؟", "abcdef ابج"))
    }

    @Test fun orchestratorCorrectsOnceWithoutTools() = runBlocking {
        val first = """{"mode":"chat","answer":"تم الحفظ: اسم ابنك Sami","citations":[]}"""
        val second = """{"mode":"chat","answer":"Your son's name is Sami.","citations":[]}"""
        val choices = mutableListOf<String>()
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                choices.add(toolChoice)
                if (choices.size == 1) return ModelTurn(first)
                assertEquals(0, tools.length())
                assertEquals("Rewrite the whole answer in English. Keep citation numbers and quotes unchanged.",
                    messages.getJSONObject(messages.length() - 1).getString("content"))
                return ModelTurn(second)
            }
        }
        val result = NativeToolOrchestrator(provider, emptyList(), emptyMap())
            .run("Hello", envelopeMode = true)
        assertEquals(second, result.text)
        assertEquals(listOf("auto", "none"), choices)
        assertEquals(2, result.modelRounds)
    }

    @Test fun b5FrenchAnswerRequiresEnglishRewrite() {
        val question = "Compare the monthly minimum wage in France, Spain and Germany in 2025."
        val french = "Le salaire minimum est fixé à l'heure et la France suit dans le classement."
        assertEquals("Rewrite the whole answer in English. Keep citation numbers and quotes unchanged.",
            AnswerLanguage.correction(question, french))
        assertNull(AnswerLanguage.correction(question,
            "The minimum wage is higher in Germany and the comparison is based on gross pay."))
        assertNull(AnswerLanguage.correction("Comparez le salaire minimum en France et en Espagne.", french))
        assertNotNull(AnswerLanguage.correction("Comparez le salaire minimum en France et en Espagne.",
            "The minimum wage is higher in Germany and the comparison is based on gross pay."))
    }

    @Test fun theLanguageTheOwnerAskedForWins() {
        assertEquals("en", AnswerLanguage.required("ترجم السيرة الذاتية الى الانجليزية"))
        assertEquals("fr", AnswerLanguage.required(
            "Traduis en français : \"The meeting is moved to Thursday at 10 a.m.\""))
        assertEquals("en", AnswerLanguage.required("kifak, fik t2elle shou ekteb bi email? write it in English"))
        assertEquals("en", AnswerLanguage.required("اكتب لي رسالة بالإنجليزية"))
        assertEquals("ar", AnswerLanguage.required("ما أهمية اللغة الإنجليزية في لبنان؟"))
    }

    @Test fun anEnglishTranslationOfAnArabicTextIsNotSentBackToArabic() {
        val english = "إليك الترجمة: We apologise for the delay in delivering the shipment because of the dock " +
            "workers' strike, " +
            "and we will inform you of the new date within two days."
        assertNull(AnswerLanguage.correction("ترجم إلى الإنجليزية: نعتذر عن التأخير", english))
    }

    @Test fun aLanguageMentionedInAQuestionIsNotAnOrder() {
        assertEquals("ar", AnswerLanguage.required("كم عدد الناطقين بالفرنسية في لبنان؟"))
        assertEquals("ar", AnswerLanguage.required("كيف بقول شكرا بالفرنسي؟"))
    }

    @Test fun verbsMustBeWholeWords() {
        assertEquals("ar", AnswerLanguage.required("شو معنى الورد بالفرنسي"))
        assertEquals("ar", AnswerLanguage.required("شو يعني صغير بالانجليزي"))
        assertEquals("en", AnswerLanguage.required(
            "Write a cover letter for a nursing job at a hospital in Beirut in English"))
        assertEquals("en", AnswerLanguage.required("عطيني ملخص بالانجليزي"))
    }

    @Test fun anArabiziQuestionKeepsAnArabiziAnswer() {
        assertNull(AnswerLanguage.correction("kifak, shu 3am ta3mel?", "Mni7 ktir, w enta? 3am sa3dak bi ayya shi."))
        assertTrue(AnswerLanguage.correction("kifak, shu 3am ta3mel?",
            "أنا بخير، شكراً لسؤالك. كيف يمكنني مساعدتك اليوم؟")!!.contains("Arabizi"))
        assertNotNull(AnswerLanguage.correction("shu l a5bar? answer in english",
            "أنا بخير، شكراً لسؤالك. كيف يمكنني مساعدتك اليوم؟"))
    }

    @Test fun theModelsDeclaredLanguageDecidesNotAWordList() {
        // Owner's rule (Dec 12 2026): he can ask for a language in any words; the model states its choice.
        assertNull(AnswerLanguage.correctionFor("en", "The meeting moved to Tuesday.", "خلّيها بلغة الإنجليز لو سمحت"))
        assertNotNull(AnswerLanguage.correctionFor("en", "تم نقل الاجتماع إلى الثلاثاء",
            "خلّيها بلغة الإنجليز لو سمحت"))
        assertNull(AnswerLanguage.correctionFor("ar-lb", "إيه، الاجتماع صار نهار التلاتا.", "Is the meeting moved?"))
        assertNotNull(AnswerLanguage.correctionFor("arabizi", "أنا بخير شكراً", "kifak?"))
        // Nothing stated: the script he wrote in.
        assertNotNull(AnswerLanguage.correctionFor(null, "The capital is Beirut.", "ما عاصمة لبنان؟"))
    }

    /** Dot M37, M38. */
    @Test fun aDeclaredFrenchAnswerStaysFrenchAndEightWordsAreEnoughToTell() {
        val french = "Le prix de la maison est dans les documents du notaire."
        assertNull(AnswerLanguage.correctionFor("fr", french, "x"))
        assertNotNull(AnswerLanguage.correctionFor("fr", "The price of the house is in the papers.", "x"))
        assertNotNull("eight words", AnswerLanguage.correctionFor("en", "Le prix est dans les papiers du notaire", "x"))
    }

    /** Dot M40. */
    @Test fun anAnswerDeclaredArabicAndWrittenInArabicStands() {
        assertNull(AnswerLanguage.correctionFor("ar", "الاجتماع صار نهار الثلاثاء في الساعة العاشرة صباحاً.", "x"))
        assertNotNull(AnswerLanguage.correctionFor(
            "ar", "The meeting has been moved to Tuesday at ten in the morning.", "x"))
    }
}
