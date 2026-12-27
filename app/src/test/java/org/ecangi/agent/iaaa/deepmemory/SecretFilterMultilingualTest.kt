package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** C4 multilingual privacy: secrets are recognised by their shape and by labels in several scripts; ordinary text is
 * not blocked. */
class SecretFilterMultilingualTest {
    @Test fun aCardNumberIsASecretWhateverItsDigitsLookLike() {
        assertTrue("arabic-indic digits", SecretFilter.isSecret("٤٥٣٢ ١٢٣٤ ٥٦٧٨ ٩٠١٢"))
        assertTrue("ascii digits", SecretFilter.isSecret("4532 1234 5678 9012"))
    }

    @Test fun aPasswordIsASecretInItsOwnLanguage() {
        assertTrue("zh", SecretFilter.isSecret("密码：hunter22"))
        assertTrue("ru", SecretFilter.isSecret("пароль: abc123"))
        assertTrue("es", SecretFilter.isSecret("contraseña: xyz9"))
        assertTrue("de", SecretFilter.isSecret("Passwort: xyz9"))
        assertTrue("tr", SecretFilter.isSecret("şifre: 1234"))
        assertTrue("ko", SecretFilter.isSecret("비밀번호: abc"))
        assertTrue("ja", SecretFilter.isSecret("パスワード: abc"))
        assertTrue("ar", SecretFilter.isSecret("كلمة السر: abc"))
    }

    @Test fun ordinaryMultilingualTextIsNotBlocked() {
        assertFalse(SecretFilter.isSecret("Mi cita es el martes 9"))
        assertFalse(SecretFilter.isSecret("我喜欢蓝色"))
        assertFalse(SecretFilter.isSecret("Ma voiture est bleue, 2 portes"))
        assertFalse(SecretFilter.isSecret("أنا أحب ٣ قطط"))
    }

    @Test fun maskingChangesOnlyTheSecretSpan() {
        val masked = SecretFilter.mask("密码：hunter22 ok")
        assertFalse(masked.contains("hunter22"))
        assertTrue(masked.contains("•••"))
        assertEquals("أنا أحب ٣ قطط", SecretFilter.mask("أنا أحب ٣ قطط"))
        assertEquals("Ma voiture est bleue, 2 portes", SecretFilter.mask("Ma voiture est bleue, 2 portes"))
    }
}
