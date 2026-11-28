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
}
