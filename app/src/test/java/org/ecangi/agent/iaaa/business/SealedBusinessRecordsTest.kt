package org.ecangi.agent.iaaa.business

import org.junit.Assert.assertThrows
import org.junit.Test

/** Pure check of the exact key validator used before Android filesystem access. */
class SealedBusinessRecordsTest {
    @Test fun verifiesNarrowLaneBeforeFilesystemAccess() {
        requireBusinessRecordKey("business-registry")
        requireBusinessRecordKey("catalog-example-business")
        for (invalid in listOf("catalog-", "catalog-../../p", "registry-other", "catalog-x.json", "CATALOG-a")) {
            assertThrows(IllegalArgumentException::class.java) { requireBusinessRecordKey(invalid) }
        }
    }
}
