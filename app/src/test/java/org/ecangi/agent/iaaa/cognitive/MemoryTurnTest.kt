package org.ecangi.agent.iaaa.cognitive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** T4 held-out CH17: recall turns are never offered memory writes; save/forget requests still are. */
class MemoryTurnTest {
    @Test fun recallQuestionsAreReadOnlyInFiveRegisters() {
        listOf(
            "بتتذكّر شو اسم القهوة اللي سجّلتها عندك بملفّي؟ رجّعلي الاسم المحفوظ بكلام لبناني.",   // CH17 itself
            "ما الرمز المحفوظ في معلوماتي لتسمية الغرفة؟",
            "Tzakkar mn ma3loumete l ma7fouza: shou esem el tool?",
            "What did I tell you my blood group was?",
            "Tu te souviens du nom de mon médecin ?",
            "شو كان رقم الشقة اللي خبرتك عنه؟"
        ).forEach { assertTrue(it, MemoryTurn.readOnly(it)) }
    }

    @Test fun saveChangeOrForgetRequestsKeepTheWriteTools() {
        listOf(
            "تذكّر إنو اسم القهوة المفضلة بن الساحة",
            "احفظ إنو موعدي الثلاثاء",
            "Remember that my car is a Kia",
            "Do you remember my coffee? Update my saved memory: it is now Najjar.",
            "Retiens que mon médecin s'appelle Haddad",
            "e7faz enno el meeting yom el sabet",
            "انسى اللي قلتلك عن الشقة"
        ).forEach { assertFalse(it, MemoryTurn.readOnly(it)) }
    }

    @Test fun ordinaryQuestionsAreUntouched() {
        listOf("What is the capital of Peru?", "اكتبلي رسالة لأحمد", "3melle jadwal").forEach { assertFalse(it, MemoryTurn.readOnly(it)) }
    }

    /** E01 (ChatGPT audit of 79058c4): "remember my" inside a question matched SAVE and re-enabled writes. */
    @Test fun interrogativeRememberOnRecallStaysReadOnly() {
        listOf(
            "Do you remember my coffee preference?",
            "Did you remember that my car is blue?",
            "Do you remember my saved coffee?"
        ).forEach { assertTrue(it, MemoryTurn.readOnly(it)) }
    }

    @Test fun explicitSaveForgetAndMixedRequestsKeepWriteTools() {
        listOf(
            "Remember that my coffee is Najjar.",
            "Remember this: my car is a Kia.",
            "Forget my coffee preference.",
            "Do you remember my coffee? Update my saved memory: it is now Najjar."
        ).forEach { assertFalse(it, MemoryTurn.readOnly(it)) }
    }
    @Test fun recallModifiersDoNotEnableWrites() {
        listOf(
            "Do you still remember that my car is blue?",
            "Did you actually remember my coffee preference?",
            "Do you really remember this detail?"
        ).forEach { assertTrue(it, MemoryTurn.readOnly(it)) }
    }

    @Test fun imperativeRememberInMixedTurnKeepsWrites() {
        listOf(
            "Do you remember my coffee preference? Remember my new preference: Najjar.",
            "Recall my coffee preference and remember my new preference: Najjar.",
            "Do you remember my coffee? Please remember that it is Najjar."
        ).forEach { assertFalse(it, MemoryTurn.readOnly(it)) }
    }
}
