package org.ecangi.agent.iaaa.photos

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CancellationException

class PhotoReadbackRegressionTest {
    @Test fun streamingPreservesLargeContent() {
        val source = ByteArray(24 * 1024 * 1024) { (it % 251).toByte() }
        val out = ByteArrayOutputStream()
        var checks = 0
        PhotoLibrary.transfer(ByteArrayInputStream(source), out) { checks++ }
        assertArrayEquals(source, out.toByteArray())
        assertTrue(checks > 300)
    }

    @Test fun streamingHonorsCancellationBetweenChunks() {
        val input = ByteArrayInputStream(ByteArray(512 * 1024))
        val out = ByteArrayOutputStream()
        var checks = 0
        val error = runCatching {
            PhotoLibrary.transfer(input, out) {
                if (++checks == 3) throw CancellationException("stop")
            }
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertEquals(128 * 1024, out.size())
    }

    @Test fun boundedDecodeHandlesLargeAndPanoramicImages() {
        assertEquals(4, PhotoEdit.sampleSize(12000, 8000, 6_000_000))
        assertEquals(4, PhotoEdit.sampleSize(100000, 1000, 10_000_000))
        assertEquals(1, PhotoEdit.sampleSize(800, 600, 1_000_000))
        assertTrue(runCatching { PhotoEdit.sampleSize(-1, 100, 1000) }.isFailure)
    }

    @Test fun paginationIncludesPhotosBeyondFormerCap() {
        val photos = (1L..20_501L).map {
            PhotoLogic.Photo(it, "photo_$it", "Test", "Pictures/Test/", it, 100, 10, 10, "image/png")
        }
        assertEquals(20_501, photos.size)
        assertEquals(20_001L, PhotoTools.page(photos, 20_000, 200).first().id)
        assertEquals(20_501L, PhotoTools.page(photos, 20_400, 200).last().id)
        assertEquals(101, PhotoTools.page(photos, 20_400, 200).size)
    }

    @Test fun mixedIdsCannotSilentlyDispatchSubset() {
        val error = runCatching { PhotoTools.requireAllKnown(listOf(1L, 99L, 2L), setOf(1L, 2L)) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertTrue(error!!.message!!.contains("99"))
        assertEquals(listOf(2L, 1L), PhotoTools.requireAllKnown(listOf(2L, 1L), setOf(1L, 2L)))
    }

    @Test fun permissionsDistinguishSelectedOwnedAndDenied() {
        assertEquals(PhotoLibrary.Access.FULL, PhotoLibrary.classifyAccess(33, true, false))
        assertEquals(PhotoLibrary.Access.OWNED_ONLY, PhotoLibrary.classifyAccess(33, false, false))
        for (sdk in listOf(34, 35)) {
            assertEquals(PhotoLibrary.Access.SELECTED, PhotoLibrary.classifyAccess(sdk, false, true))
            assertEquals(PhotoLibrary.Access.FULL, PhotoLibrary.classifyAccess(sdk, true, true))
            assertEquals(PhotoLibrary.Access.OWNED_ONLY, PhotoLibrary.classifyAccess(sdk, false, false))
        }
        assertEquals(PhotoLibrary.Access.DENIED, PhotoLibrary.classifyAccess(28, false, false))
    }

    /** One photo read before and after the request, as Eagle reads it. */
    private fun trashStatus(before: Boolean, after: Boolean?, desired: Boolean): PhotoLibrary.TrashStatus {
        fun row(trashed: Boolean) = PhotoTrashReadback.Snapshot("content://media/1", 7, "v1", trashed)
        return PhotoLibrary.TrashStatus.valueOf(
            PhotoTrashReadback.classify(row(before), after?.let(::row), desired).name)
    }

    @Test fun trashApprovalCannotReplaceIndividualReadback() {
        val verified = trashStatus(false, true, true)
        val unchanged = trashStatus(false, false, true)
        val unknown = trashStatus(false, null, true)
        assertEquals(PhotoLibrary.TrashStatus.VERIFIED, verified)
        assertEquals(PhotoLibrary.TrashStatus.UNCHANGED, unchanged)
        assertEquals(PhotoLibrary.TrashStatus.UNCONFIRMED, unknown)
        val receipt = PhotoLibrary.TrashReceipt(false, listOf(
            PhotoLibrary.TrashItem(1, verified), PhotoLibrary.TrashItem(2, unchanged),
            PhotoLibrary.TrashItem(3, unknown)))
        val json = JSONObject(PhotoTools.trashJson(receipt, true))
        assertEquals("PARTIAL", json.getString("status"))
        assertFalse(json.getBoolean("approved"))
        assertEquals(1, json.getInt("trashed"))
        assertEquals(3, json.getJSONArray("items").length())
        assertEquals(PhotoLibrary.TrashStatus.VERIFIED, trashStatus(true, false, false))
    }
}
