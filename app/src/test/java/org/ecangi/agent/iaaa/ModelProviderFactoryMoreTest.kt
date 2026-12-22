package org.ecangi.agent.iaaa

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelProviderFactoryMoreTest {
    @get:Rule val folder = TemporaryFolder()

    @After fun restore() {
        ModelProviderFactory.readWebToolOverride = null
        ModelProviderFactory.modelOverride = null
    }

    private val fake = object : NativeTool {
        override val definition = ToolDefinition("fake_reader", "A synthetic page reader", JSONObject())
        override suspend fun execute(arguments: JSONObject): String = "{}"
    }

    @Test fun theApprovedPrimaryProviderIsDeepSeek() {
        assertEquals("deepseek", ModelProviderFactory.PRIMARY_PROVIDER_ID)
    }

    @Test fun aReadWebOverrideReceivesTheTurnsLedgerAndReplacesTheProductionTool() {
        val ledger = SourceLedger(folder.newFolder())
        var seen: SourceLedger? = null
        ModelProviderFactory.readWebToolOverride = { l -> seen = l; fake }
        val tool = ModelProviderFactory.createReadWebTool(ledger)
        assertSame(fake, tool)
        assertSame(ledger, seen)
        assertEquals("fake_reader", tool.definition.name)
    }

    @Test fun clearingTheOverrideBringsTheProductionReaderBack() {
        ModelProviderFactory.readWebToolOverride = { fake }
        ModelProviderFactory.readWebToolOverride = null
        val tool = ModelProviderFactory.createReadWebTool(SourceLedger(folder.newFolder()))
        assertTrue(tool is ReadWebPageNativeTool)
        assertNull(ModelProviderFactory.readWebToolOverride)
    }

    @Test fun theModelOverrideIsAPlainSettableHook() {
        ModelProviderFactory.modelOverride = { _ -> error("not called here") }
        assertNotNull(ModelProviderFactory.modelOverride)
        ModelProviderFactory.modelOverride = null
        assertNull(ModelProviderFactory.modelOverride)
    }
}
