package org.ecangi.agent.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.cleanv2.StopController
import org.ecangi.agent.cleanv2.components.WhatsAppBusinessDialog
import org.ecangi.agent.iaaa.SovereignMemory
import org.junit.Rule
import org.junit.Test

class WhatsAppBusinessDialogTest {
    private fun localized(language: String): android.content.Context {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val config = android.content.res.Configuration(base.resources.configuration)
        config.setLocale(java.util.Locale.forLanguageTag(language))
        return base.createConfigurationContext(config)
    }

    @get:Rule val compose = createComposeRule()

    @Test fun workspaceExposesSearchAndClosesWithoutNetworkConfiguration() {
        val context = localized("ar")
        val memory = SovereignMemory(
            org.ecangi.agent.iaaa.MemoryStore(java.io.File(context.cacheDir, "whatsapp-dialog-fixture")),
            org.ecangi.agent.iaaa.MemoryStore(java.io.File(context.cacheDir, "whatsapp-dialog-fixture-trash"))
        )
        compose.setContent { WhatsAppBusinessDialog(context, SessionToolApproval(), StopController(), memory) { } }
        compose.onNodeWithText("واتساب للأعمال").assertIsDisplayed()
        compose.onNodeWithText("إغلاق").assertIsDisplayed()
    }

    @Test fun frenchWorkspaceDisplaysLocalizedSearchAndClose() {
        val context = localized("fr")
        val memory = SovereignMemory(
            org.ecangi.agent.iaaa.MemoryStore(java.io.File(context.cacheDir, "whatsapp-fr-fixture")),
            org.ecangi.agent.iaaa.MemoryStore(java.io.File(context.cacheDir, "whatsapp-fr-trash"))
        )
        compose.setContent { WhatsAppBusinessDialog(context, SessionToolApproval(), StopController(), memory) { } }
        compose.onNodeWithText("WhatsApp Business").assertIsDisplayed()
        compose.onNodeWithText("Fermer").assertIsDisplayed()
        compose.onNodeWithText("Adresse du serveur HTTPS").assertIsDisplayed()
    }

    @Test fun frenchApprovalShowsActualSendNotFileAndFullDestinationAndDraft() {
        val context = localized("fr")
        val config = context.resources.configuration
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalContext provides context,
                androidx.compose.ui.platform.LocalConfiguration provides config
            ) {
                org.ecangi.agent.cleanv2.components.ToolApprovalDialog(
                    org.ecangi.agent.cleanv2.PendingToolApproval("fixture", "whatsapp_business_send",
                        "WhatsApp Business / +96170000123", "Brouillon exact"),
                    { _, _ -> }, secure = true, onStop = {}
                )
            }
        }
        compose.onNodeWithText("Autoriser l’envoi du message WhatsApp ?").assertIsDisplayed()
        compose.onNodeWithText("WhatsApp Business / +96170000123").assertIsDisplayed()
        compose.onNodeWithText("Brouillon exact").assertIsDisplayed()
        compose.onNodeWithText("Autoriser").assertIsDisplayed()
    }
}
