package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryCodeTest {
    private fun body(typed: String) = RecoveryCode.normalize(typed.toCharArray())?.let { String(it) }

    @Test fun codesAreLongRandomAndReadBackHoweverHeTypesThem() {
        val codes = List(200) { RecoveryCode.create() }
        assertEquals(200, codes.toSet().size)
        assertTrue(codes.all { Regex("EAGLE(-[0-9A-HJKMNP-TV-Z]{4}){9}").matches(it) })
        val code = codes.first()
        val plain = checkNotNull(body(code))
        assertEquals(32, plain.length)
        listOf(code.lowercase(), code.replace("-", ""), code.replace("-", " "), code.removePrefix("EAGLE-"),
            code.removePrefix("EAGLE-").replace('0', 'O').replace('1', 'l'))
            .forEach { assertEquals(it, plain, body(it)) }
        val arabic = code.map { if (it.isDigit()) '\u0660' + (it - '0') else it }.joinToString("")
        assertEquals(plain, body(arabic))
    }

    @Test fun aMistypedOrShortCodeIsRefusedBeforeAnyFileIsTried() {
        val code = RecoveryCode.create().removePrefix("EAGLE-")
        val changed = (if (code[0] == 'A') 'B' else 'A') + code.drop(1)
        listOf(changed, code.dropLast(1), code + "A", "", "my passphrase").forEach { assertNull(it, body(it)) }
        assertNotNull(body(code))
    }

    @Test fun aCodeTypedInAChatIsMaskedLikeAnyOtherSecret() {
        val code = RecoveryCode.create()
        assertTrue(SecretFilter.isSecret("my code is $code"))
        assertEquals("my code is •••", SecretFilter.mask("my code is $code"))
    }

    @Test fun bareCodeBeginningWithAnAliasOfTheFormatLabelIsRecognizedAndMasked() {
        val raw = "EAG1E" + "0".repeat(27)
        val alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        val sum = java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.US_ASCII))
        val check = sum.take(4).map { alphabet[(it.toInt() and 255) % 32] }.joinToString("")
        val plain = raw + check
        val alias = plain.replaceFirst("EAG1E", "EAGLE")
        assertEquals(raw, body("EAGLE-" + alias.chunked(4).joinToString("-")))
        assertEquals(raw, body(plain))
        assertEquals(raw, body(alias))
        assertTrue(SecretFilter.isSecret("my code is $alias"))
        assertEquals("my code is •••", SecretFilter.mask("my code is $alias"))
    }
}
