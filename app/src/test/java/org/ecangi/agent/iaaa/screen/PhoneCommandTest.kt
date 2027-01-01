package org.ecangi.agent.iaaa.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneCommandTest {
    @Test fun shortPhoneOrdersAreCommands() {
        listOf("افتح إعدادات البطارية", "إيجل، افتح الكاميرا", "اذهب إلى الإعدادات", "open the camera",
            "Eagle, go to Settings", "ouvre WhatsApp", "اضغط على زر البحث").forEach {
            assertTrue(it, PhoneCommand.isCommand(it)) }
    }

    @Test fun questionsAndResearchAreNot() {
        listOf("ما هي فرص العمل عن بعد في لبنان؟", "حلل سوق العمل لشخص يتقن ثلاث لغات",
            "what is the population of Lebanon", "ماذا يوجد على الشاشة الآن؟").forEach {
            assertFalse(it, PhoneCommand.isCommand(it)) }
    }

    @Test fun aLongMessageStartingWithAVerbIsNotAShortCommand() {
        assertFalse(PhoneCommand.isCommand(
            "افتح لي موضوع البحث عن العمل وادرس كل الخيارات المتاحة في لبنان والخليج وأوروبا مع الأرقام والمصادر والرواتب"))
    }

    @Test fun feminineAndForMeFormsAreCommandsToo() {
        listOf("ايجل ادخلي الى ملف الصور عندي", "افتحي الكاميرا", "افتحلي الواتساب", "نسر افتح الإعدادات").forEach {
            assertTrue(it, PhoneCommand.isCommand(it)) }
    }

    @Test fun wordsThatOnlyStartLikeAVerbAreNot() {
        listOf("شوفة حلوة", "خدمة العملاء سيئة", "شوف شو صار بالانتخابات", "اعرض لي أسعار الذهب اليوم",
            "show me the population of France").forEach { assertFalse(it, PhoneCommand.isCommand(it)) }
    }
}
