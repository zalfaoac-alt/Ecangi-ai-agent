package org.ecangi.agent.iaaa.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ResourcesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun eachValueSaysHowItWasObtained() {
        assertEquals("memory (PSS): 12 KB (MEASURED)",
            Resources.line(Resources.Value("memory (PSS)", 12, "KB", Resources.Basis.MEASURED)))
        assertEquals("battery used by Eagle: — (UNAVAILABLE)",
            Resources.line(Resources.Value("battery used by Eagle", null, "", Resources.Basis.UNAVAILABLE)))
    }

    @Test fun sizesAreSummedAndOnlyLargeStoresAreReported() {
        File(tmp.root, "a").writeBytes(ByteArray(10)); File(tmp.root, "d").mkdirs();
            File(tmp.root, "d/b").writeBytes(ByteArray(5))
        assertEquals(15L, Resources.dirSize(tmp.root))
        // operational stores only (F06)
        assertTrue(Resources.largeStores(listOf("x.json" to Resources.STORE_WARN_BYTES)).isEmpty())
        assertEquals(1, Resources.largeStores(listOf("x.json" to Resources.STORE_WARN_BYTES + 1)).size)
    }
}
