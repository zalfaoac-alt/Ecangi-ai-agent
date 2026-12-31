package org.ecangi.agent.iaaa.photos

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoTrashReadbackTest {
    private val before = PhotoTrashReadback.Snapshot("content://media/external/images/2", 12L, "db-a", false)

    @Test fun replacedItemsAndStoreVersionChangesNeverVerifyTrash() {
        val after = before.copy(trashed = true)
        assertEquals(PhotoTrashReadback.Outcome.UNCONFIRMED, PhotoTrashReadback.classify(before,
            after.copy(generationAdded = 13L), true))
        assertEquals(PhotoTrashReadback.Outcome.UNCONFIRMED, PhotoTrashReadback.classify(before,
            after.copy(storeVersion = "db-b"), true))
        assertEquals(PhotoTrashReadback.Outcome.UNCONFIRMED, PhotoTrashReadback.classify(before,
            after.copy(target = "content://media/external/images/3"), true))
    }

    @Test fun onlyObservedTransitionsOfTheSameItemAreVerified() {
        val after = before.copy(trashed = true)
        assertEquals(PhotoTrashReadback.Outcome.VERIFIED, PhotoTrashReadback.classify(before, after, true))
        assertEquals(PhotoTrashReadback.Outcome.VERIFIED, PhotoTrashReadback.classify(after, before, false))
        assertEquals(PhotoTrashReadback.Outcome.UNCHANGED, PhotoTrashReadback.classify(before, before, true))
        assertEquals(PhotoTrashReadback.Outcome.UNCHANGED, PhotoTrashReadback.classify(after, after, true))
    }

    @Test fun missingOrUnestablishedIdentityRemainsUnknown() {
        assertEquals(PhotoTrashReadback.Outcome.UNCONFIRMED, PhotoTrashReadback.classify(before, null, true))
        assertEquals(PhotoTrashReadback.Outcome.UNCONFIRMED,
            PhotoTrashReadback.classify(before.copy(generationAdded = 0), before.copy(generationAdded = 0,
            trashed = true), true))
    }
}
