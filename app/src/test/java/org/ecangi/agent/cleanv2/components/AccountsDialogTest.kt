package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.composio.AccountRules
import org.ecangi.agent.iaaa.composio.ComposioClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The dialog only edits [AccountRules]; these are the edits its controls make. */
class AccountsDialogTest {
    private class Memory : AccountRules.Persistence {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) { this.text = text }
    }

    @Test fun aChoiceThatWasNotSavedIsSaidInEveryLanguage() {
        assertEquals(3, listOf("ar", "en", "fr").map(AccountsText::notSaved).toSet().size)
        assertEquals(3, listOf("ar", "en", "fr").map(AccountsText::twoRoutes).toSet().size)
    }

    @Test fun theKindButtonAndTheSwitchChangeTheStoredRule() {
        AccountRules.use(Memory())
        AccountRules.visible("outlook", listOf(ComposioClient.Account("ca_7", "boss@work.test")))
        AccountRules.update("ca_7") { it.copy(kind = AccountsText.other(it.kind)) }
        AccountRules.update("ca_7") { it.copy(excluded = !false) }
        val rule = AccountRules.all().getValue("ca_7")
        assertEquals(AccountRules.Kind.WORK, rule.kind)
        assertTrue(rule.excluded)
    }
}
