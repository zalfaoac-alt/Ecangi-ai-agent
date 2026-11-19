package org.ignacio.next.core

import org.junit.Assert.*
import org.junit.Test

class IntentRouterTest {
    @Test fun simpleQuestionsNeverTriggerResearch() {
        val france = IntentRouter.classify(
            "ما عاصمة فرنسا؟ أجب بكلمة واحدة، ولا تستخدم الإنترنت أو أي أداة بحث.")
        assertEquals(OwnerIntent.Conversation(false, false), france)
        assertEquals(OwnerIntent.Conversation(false, false),
            IntentRouter.classify("ما هي عاصمة لبنان؟ أجب بكلمتين فقط، دون بحث على الإنترنت"))
        assertEquals(OwnerIntent.Conversation(false, false),
            IntentRouter.classify("Hello"))
    }
    @Test fun explicitResearchStillWorksAndDeepResearchIsRequested() {
        assertEquals(OwnerIntent.Conversation(true, true),
            IntentRouter.classify("ابحث بعمق عن فرص تصدير التفاح واذكر مصادر"))
        assertEquals(OwnerIntent.Conversation(true, true),
            IntentRouter.classify("Deep research on the Lebanon cherry market"))
    }
    @Test fun openAppIsLocalAndNoCloudResearchIsRequired() {
        val command = IntentRouter.classify("افتح تطبيق Google Photos على هاتفي")
        assertTrue(command is OwnerIntent.OpenApplication)
        assertEquals("Google Photos على هاتفي",
            (command as OwnerIntent.OpenApplication).requestedName)
        assertEquals(OwnerIntent.OpenApplication("Gmail"),
            IntentRouter.classify("open app Gmail"))
    }
    @Test fun uiActionsAreExplicit() {
        assertEquals(OwnerIntent.TapVisible("Send"),
            IntentRouter.classify("tap Send"))
        assertEquals(OwnerIntent.TypeVisible("Hello there"),
            IntentRouter.classify("type: Hello there"))
        assertEquals(OwnerIntent.InspectScreen,
            IntentRouter.classify("اقرأ الشاشة"))
        assertEquals(OwnerIntent.ScrollVisible,
            IntentRouter.classify("scroll down"))
    }
    @Test fun spokenArabicAndEnglishAreDistinguished() {
        assertEquals("ar", IntentRouter.responseLanguage("مرحبا كيف حالك؟"))
        assertEquals("en", IntentRouter.responseLanguage("How are you today?"))
    }
}
