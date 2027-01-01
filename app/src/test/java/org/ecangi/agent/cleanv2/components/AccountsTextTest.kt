package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.composio.AccountRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AccountsTextTest {
    private val langs = listOf("ar", "en", "fr")

    @Test fun everyWordExistsInAllThreeLanguagesAndDiffers() {
        langs.forEach { l ->
            listOf(AccountsText.title(l), AccountsText.empty(l), AccountsText.close(l), AccountsText.nameHint(l),
                AccountsText.excluded(l, true), AccountsText.excluded(l, false),
                AccountsText.kind(l, AccountRules.Kind.WORK), AccountsText.kind(l, AccountRules.Kind.PERSONAL))
                .forEach { assertNotEquals("", it) }
        }
        assertNotEquals(AccountsText.title("ar"), AccountsText.title("en"))
        assertNotEquals(AccountsText.title("fr"), AccountsText.title("en"))
    }

    @Test fun anUnknownLanguageFallsBackToEnglish() = assertEquals("Linked accounts", AccountsText.title("de"))

    @Test fun theKindToggleFlipsBothWays() {
        assertEquals(AccountRules.Kind.PERSONAL, AccountsText.other(AccountRules.Kind.WORK))
        assertEquals(AccountRules.Kind.WORK, AccountsText.other(AccountRules.Kind.PERSONAL))
    }
}
