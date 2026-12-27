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

    /** Dot, 63accf68: the title and the choices count too, and what he types is looked at whatever the form is called.
     * */
    @Test fun noSecretGetsThroughUnderAnotherName() {
        listOf("""{"title":"Enter your password","fields":[{"label":"Value"}]}""", """{"title":"Пароль","fields":[{"label":"x"}]}""",
            """{"fields":[{"label":"Send me","type":"choice","options":["CVV","none"]}]}""").forEach { assertNull(it, FormSpec.parse(it)) }
        val spec = checkNotNull(FormSpec.parse("""{"title":"Booking","fields":[{"label":"Value"},{"label":"Days","type":"number"}]}"""))
        listOf("4111 1111 1111 1111", "٤١١١١١١١١١١١١١١١", "password: abc12345").forEach {
            assertEquals(it, true, spec.holdsSecret(listOf(it, ""))) }
        listOf("Paris", "2500", "12/2026").forEach { assertEquals(it, false, spec.holdsSecret(listOf(it, "5"))) }
    }
}
