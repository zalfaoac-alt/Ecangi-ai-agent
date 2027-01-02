package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ModelProviderFactoryTest {
    @Test fun productionReadWebToolIsUnmodifiedWhenOverrideIsNull() {
        assertNull(ModelProviderFactory.readWebToolOverride)
            val root = Files.createTempDirectory("ignacio-factory-junit").toFile()
            val tool = ModelProviderFactory.createReadWebTool(SourceLedger(root))
            assertTrue(tool is ReadWebPageNativeTool)
            assertEquals("read_web_page", tool.definition.name)
    }

    @Test fun bothFactoryOverridesAreNullByDefault() {
        assertNull(ModelProviderFactory.modelOverride)
        assertNull(ModelProviderFactory.readWebToolOverride)
    }
}
