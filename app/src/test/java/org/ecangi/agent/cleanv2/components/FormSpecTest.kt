package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormSpecTest {
    @Test fun whatHeFillsInBecomesOneReadableMessage() {
        val spec = checkNotNull(FormSpec.parse("""{"title":"السفر","fields":[{"label":"المدينة","type":"text"},
            {"label":"الأيام","type":"number"},
            {"label":"الدرجة","type":"choice","options":["عادية","أولى"]},{"label":"مع عائلة؟","type":"yesno"}]}"""))
        assertEquals("السفر\nالمدينة: باريس\nالأيام: 5\nالدرجة: أولى", spec.message(listOf(" باريس ", "5", "أولى", "")))
    }

    @Test fun aFormNeverAsksForASecret() {
        listOf("Password", "كلمة السر", "كلمة المرور", "Mot de passe", "PIN", "رقم البطاقة", "Card number",
            "API key").forEach {
            assertNull(it, FormSpec.parse("""{"fields":[{"label":"$it"}]}"""))
        }
    }

    @Test fun aBrokenFormStaysCode() {
        listOf("", "{}", """{"fields":[]}""", """{"fields":[{"label":""}]}""",
            """{"fields":[{"label":"a","type":"file"}]}""",
            """{"fields":[{"label":"a","type":"choice","options":["one"]}]}""")
            .forEach { assertNull(it, FormSpec.parse(it)) }
    }
}
