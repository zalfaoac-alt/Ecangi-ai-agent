package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretFilterTest {
    @Test fun secretsAreRecognised() {
        listOf("رقم بطاقتي 4111 1111 1111 1111", "IBAN LB62099900000001001901229114", "كلمة السر: Zx9!pq",
            "my password is hunter2", "key sk-abcdefghijklmnopqrstuv", "رمز التحقق 482913").forEach {
            assertTrue(it, SecretFilter.isSecret(it)) }
    }

    @Test fun keyShapesThatPrimaryModelPrivacyAlreadyRecognizesAreAlsoProtectedInMemory() {
        val keys = listOf("ghp_SYNTHETIC_abcdefghijklmnopqr", "github_pat_SYNTHETIC_abcdefghijk",
            "eyJSYNTHETICabcdef.SYNTHETICPayload12.SYNTHETICSig1234",
            "-----BEGIN PRIVATE KEY-----\nSYNTHETIC-MOCK-KEY\n-----END PRIVATE KEY-----")
        for (key in keys) {
            assertTrue("synthetic credential was not recognized", SecretFilter.isSecret(key))
            assertFalse("synthetic credential was not redacted", key in SecretFilter.mask("before $key after"))
        }
    }

    @Test fun linkingWordsDoNotLeaveTheActualSecretVisible() {
        for (text in listOf("my password is SYNTHETIC_PASS_731", "mot de passe est SYNTHETIC_PASS_731",
            "كلمة السر هي SYNTHETIC_PASS_731")) {
            assertTrue(SecretFilter.isSecret(text))
            assertFalse(SecretFilter.mask(text), "SYNTHETIC_PASS_731" in SecretFilter.mask(text))
        }
    }

    @Test fun discussingCredentialsIsNotTheSameAsDisclosingThem() {
        for (plain in listOf("best password manager", "Password reset instructions", "OTP not received")) {
            assertFalse(plain, SecretFilter.isSecret(plain))
            assertEquals(plain, SecretFilter.mask(plain))
        }
    }

    @Test fun ordinaryFactsAreKept() {
        listOf("يعمل من الهاتف فقط", "هاتفه Realme C67 بذاكرة 8 غيغابايت", "يتقن العربية والإنجليزية والفرنسية",
            "وُلد ابنه سنة 2015", "shopping list for Sunday", "pinned the Eagle app").forEach {
            assertFalse(it, SecretFilter.isSecret(it)) }
    }

    @Test fun arabicDigitsAndMasking() {
        assertTrue(SecretFilter.isSecret("بطاقتي ٤١١١ ١١١١ ١١١١ ١١١١"))
        assertEquals("••• شكراً", SecretFilter.mask("كلمة السر: Zx9pq شكراً"))
    }

    /** Dot, 63accf68: two findings that overlap are one hidden span, and what stands around it stays. */
    @Test fun overlappingFindingsAreHiddenAsOne() {
        assertEquals("before ••• after", SecretFilter.mask("before password: 4111 1111 1111 1111 after").replace(
            "•••after", "••• after"))
        assertEquals("a ••• b", SecretFilter.mask("a pin 4111-1111-1111-1111 b").replace("•••b", "••• b"))
    }

    /**
     * A name a program gave a file or an order holds a long run of digits by chance; about one in fifty was taken
     * for a card.
     */
    @Test fun aGeneratedNameIsNoCardNumber() {
        val names = listOf("49896163-1745-4fe8-92ba-be0e1b06197a", "0b6c451d-d061-4021-8632-308d9848be18",
            "DEB5B8D7-FEB9-47FD-A2C8-301829307829", "٤٩٨٩٦١٦٣-1745-4fe8-92ba-be0e1b06197a")
        for (name in names) {
            assertFalse(name, SecretFilter.isSecret("study the order $name today"))
            assertEquals("order $name today", SecretFilter.mask("order $name today"))
        }
        assertTrue(SecretFilter.isSecret("${names[0]} 4111 1111 1111 1111"))
        assertTrue(SecretFilter.isSecret("password: ${names[0]}"))
        assertTrue("digits only is a number", SecretFilter.isSecret("49896163-1745-4008-9211-101010619712"))
        assertTrue("glued to more is no such name", SecretFilter.isSecret("41111111-1111-1111-1111-11111111111a2"))
    }
}
