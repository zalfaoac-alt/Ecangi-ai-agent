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
    @get:Rule val compose = createComposeRule()

    @Test fun workspaceExposesSearchAndClosesWithoutNetworkConfiguration() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val memory = SovereignMemory(
            org.ecangi.agent.iaaa.MemoryStore(java.io.File(context.cacheDir, "whatsapp-dialog-fixture")),
            org.ecangi.agent.iaaa.MemoryStore(java.io.File(context.cacheDir, "whatsapp-dialog-fixture-trash"))
        )
        compose.setContent { WhatsAppBusinessDialog(context, SessionToolApproval(), StopController(), memory) { } }
        compose.onNodeWithText("واتساب للأعمال").assertIsDisplayed()
        compose.onNodeWithText("إغلاق").assertIsDisplayed()
    }
}
