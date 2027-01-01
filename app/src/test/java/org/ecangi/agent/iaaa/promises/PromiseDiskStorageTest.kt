package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PromiseDiskStorageTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun absentStorageAndDisplacedDamagedStorageAreDifferent() {
        val file = dir.root.resolve(PromiseStore.FILE_NAME)
        val storage = PromiseDiskStorage(file)
        assertEquals(emptyList<PromiseRecord>(), storage.read())
        dir.root.resolve(file.name + ".damaged-1").writeText("invalid synthetic data")
        assertThrows(SecureJson.Damaged::class.java) { storage.read() }
    }
}
