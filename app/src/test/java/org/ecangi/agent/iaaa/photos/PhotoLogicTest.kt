package org.ecangi.agent.iaaa.photos

import org.ecangi.agent.iaaa.photos.PhotoLogic.Hashed
import org.ecangi.agent.iaaa.photos.PhotoLogic.Photo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoLogicTest {
    private fun p(id: Long, name: String = "IMG_$id.jpg", album: String = "Camera", taken: Long = id, size: Long = 1000,
        w: Int = 100, h: Int = 100) =
        Photo(id, name, album, "DCIM/$album/", taken, size, w, h, "image/jpeg")

    @Test fun filtersFollowWhatHeAskedFor() {
        val shot = p(1, "Screenshot_2026.png", "Screenshots"); val cam = p(2, taken = 5_000, size = 5_000_000)
        assertTrue(PhotoLogic.matches(shot, PhotoLogic.Filter(screenshots = true)))
        assertFalse(PhotoLogic.matches(cam, PhotoLogic.Filter(screenshots = true)))
        assertTrue(PhotoLogic.matches(cam, PhotoLogic.Filter(minBytes = 1_000_000, from = 4_000)))
        assertFalse(PhotoLogic.matches(cam, PhotoLogic.Filter(album = "Screenshots")))
        // the trash only when asked
        assertFalse(PhotoLogic.matches(cam.copy(trashed = true), PhotoLogic.Filter()))
    }

    @Test fun albumNamesCannotEscapePictures() {
        assertEquals("عرس ريتا", PhotoLogic.safeAlbum("  عرس   ريتا "))
        assertEquals(".. secret", PhotoLogic.safeAlbum("../secret"))
        assertNull(PhotoLogic.safeAlbum("..")); assertNull(PhotoLogic.safeAlbum("  "))
    }

    @Test fun identicalAndLookAlikePhotosAreGroupedAndTheBestCopyIsSuggested() {
        val a = Hashed(p(1, w = 4000, h = 3000), "x", 0b1010L); val b = Hashed(p(2, w = 4000, h = 3000), "x", 0b1010L)
        val small = Hashed(p(3, w = 800, h = 600), "y", 0b1011L); val other = Hashed(p(4), "z", -1L)
        val exact = PhotoLogic.groups(listOf(a, b, small, other), similar = false)
        assertEquals(1, exact.size); assertEquals(setOf(1L, 2L), exact.single().map { it.photo.id }.toSet())
        val all = PhotoLogic.groups(listOf(a, b, small, other), similar = true)
        // the look-alike joins nothing already grouped twice
        assertEquals(1, all.size)
        val look = PhotoLogic.groups(listOf(Hashed(p(5, w = 4000, h = 3000), "p", 7L),
            Hashed(p(6, w = 800, h = 600), "q", 6L)), similar = true)
        assertEquals(5L, PhotoLogic.keep(look.single()).photo.id)                   // the sharper one is kept
        assertTrue(PhotoLogic.groups(listOf(Hashed(p(7), "r", 0L), Hashed(p(8), "s", -1L)), similar = true).isEmpty())
    }

    @Test fun visuallySimilarFilesNeverIncreaseTheExactDuplicateCount() {
        val groups = listOf(
            listOf(Hashed(p(1), "exact", 0), Hashed(p(2), "exact", 0)),
            listOf(Hashed(p(3), "first", 1), Hashed(p(4), "second", 2), Hashed(p(5), "third", 3))
        )
        assertEquals(1, PhotoLogic.duplicateCounts(groups).exactExtraCopies)
        assertEquals(3, PhotoLogic.duplicateCounts(groups).similarPhotos)
        assertEquals(0, PhotoLogic.duplicateCounts(groups.drop(1)).exactExtraCopies)
    }

    @Test fun mixedGroupReportsItsExactPairSeparatelyFromLookAlikes() {
        val groups = PhotoLogic.groups(listOf(Hashed(p(1), "same", 0L),
            Hashed(p(2), "same", 0L), Hashed(p(3), "different", 1L)), true)
        assertEquals(1, PhotoLogic.duplicateCounts(groups).exactExtraCopies)
        assertEquals(3, PhotoLogic.duplicateCounts(groups).similarPhotos)
    }

    @Test fun hashesAreStable() {
        assertEquals(64, PhotoLogic.sha256("abc".toByteArray()).length)
        val flat = IntArray(72) { 100 }; assertEquals(0L, PhotoLogic.dHash(flat))
        val falling = IntArray(72) { 200 - (it % 9) * 10 }; assertEquals(-1L, PhotoLogic.dHash(falling))
        assertEquals(64, PhotoLogic.distance(0L, -1L))
    }

    @Test fun sizedVariantJoinsExactCopiesWithoutRepeatingIds() {
        val a = Hashed(p(1), "same", 0L)
        val b = Hashed(p(2), "same", 0L)
        val c = Hashed(p(3), "resized", 1L)
        assertEquals(setOf(1L, 2L, 3L), PhotoLogic.groups(listOf(a, b, c), true).single().map { it.photo.id }.toSet())
    }

    @Test fun similarHashChainCannotGroupDistantEndpoints() {
        val a = Hashed(p(1), "a", 0L)
        val b = Hashed(p(2), "b", 31L)
        val c = Hashed(p(3), "c", 1023L)
        val grouped = PhotoLogic.groups(listOf(a, b, c), true)
        assertEquals(setOf(1L, 2L), grouped.single().map { it.photo.id }.toSet())
    }

    @Test fun duplicateGroupingPropagatesStop() {
        var checks = 0
        val failure = runCatching {
            PhotoLogic.groups(listOf(Hashed(p(1), "one", 0L), Hashed(p(2), "two", 1L)), true) {
                if (++checks == 2) throw java.util.concurrent.CancellationException("stop")
            }
        }.exceptionOrNull()
        assertTrue(failure is java.util.concurrent.CancellationException)
    }
}
