package org.ecangi.agent.iaaa.photos

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhotoMoveReceiptTest {
    private val destination = "Pictures/Selected/"
    private val initial = PhotoMoveReceipt.Location("Pictures/Original/", 128, 12, 12, "version-a")
    private val result = initial.copy(relativePath = destination)

    @Test fun onlyMatchingReadBackAfterARealAcceptedUpdateCountsAsMove() {
        assertEquals(PhotoMoveReceipt.Item.MOVED, PhotoMoveReceipt.classify(initial, result, destination, true))
        assertEquals(PhotoMoveReceipt.Item.UNCONFIRMED, PhotoMoveReceipt.classify(initial, null, destination, true))
        assertEquals(PhotoMoveReceipt.Item.UNCONFIRMED, PhotoMoveReceipt.classify(initial, initial, destination, true))
        assertEquals(PhotoMoveReceipt.Item.UNCONFIRMED,
            PhotoMoveReceipt.classify(initial, result.copy(bytes = 0), destination, true))
        assertEquals(PhotoMoveReceipt.Item.UNCONFIRMED,
            PhotoMoveReceipt.classify(initial, result.copy(bytes = 130), destination, true))
        assertEquals(PhotoMoveReceipt.Item.UNCONFIRMED, PhotoMoveReceipt.classify(initial, result, destination, false))
    }

    @Test fun replacementWithTheSameSizeNeverCountsAsMovedOrAlreadyThere() {
        val original = initial.copy(generationAdded = 12)
        val replaced = result.copy(generationAdded = 13, generationModified = 13)
        assertEquals(PhotoMoveReceipt.Item.UNCONFIRMED, PhotoMoveReceipt.classify(original,
            result.copy(storeVersion = "version-b"), destination, true))
        assertEquals(PhotoMoveReceipt.Item.UNCONFIRMED, PhotoMoveReceipt.classify(original, replaced, destination,
            true))
        assertEquals(PhotoMoveReceipt.Item.UNCONFIRMED,
            PhotoMoveReceipt.classify(original.copy(relativePath = destination), replaced, destination, false))
        assertEquals(PhotoMoveReceipt.Item.UNCONFIRMED,
            PhotoMoveReceipt.classify(initial.copy(generationAdded = 0), result, destination, true))
    }

    @Test fun genuineMoveMayAdvanceModificationGenerationButNotIdentity() {
        assertEquals(PhotoMoveReceipt.Item.MOVED,
            PhotoMoveReceipt.classify(initial, result.copy(generationModified = 13), destination, true))
    }

    @Test fun aReadablePhotoAlreadyInTheAlbumIsNotAMove() {
        assertEquals(PhotoMoveReceipt.Item.ALREADY_THERE, PhotoMoveReceipt.classify(result, result, destination, false))
        assertEquals(PhotoMoveReceipt.Item.UNCONFIRMED, PhotoMoveReceipt.classify(null, result, destination, true))
    }

    @Test fun receiptMustAccountForAllRequestedPhotosWithoutCoercions() {
        val batch = PhotoMoveReceipt.Batch(4, 1, 1, 2)
        val valid = JSONObject(batch.json("Selected"))
        assertEquals(batch, PhotoMoveReceipt.parse(valid))
        assertNull(PhotoMoveReceipt.parse(JSONObject(valid.toString()).put("unconfirmed", 0)))
        assertNull(PhotoMoveReceipt.parse(JSONObject(valid.toString()).put("moved", "1")))
        assertNull(PhotoMoveReceipt.parse(JSONObject(valid.toString()).put("destination_read_back", "true")))
        assertNull(PhotoMoveReceipt.parse(JSONObject("""{"moved":4,"requested":4}""")))
    }
}
