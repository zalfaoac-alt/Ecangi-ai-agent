package org.ecangi.agent.iaaa.photos

import android.content.ContentUris
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PhotoPublicationAndroidTest {
    @SdkSuppress(minSdkVersion = 29) @Test fun originalAndStreamingCopyHaveIdenticalPublishedBytes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val lib = PhotoLibrary(context)
        val album = "EagleTest-" + UUID.randomUUID().toString().take(12)
        val volume = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val ids = mutableListOf<Long>()
        try {
            val bytes = ByteArrayOutputStream().also { out ->
                val image = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
                try {
                    image.eraseColor(0xff215987.toInt())
                    assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, out))
                } finally { image.recycle() }
            }.toByteArray()
            val original = requireNotNull(lib.create("source.png", album, "image/png") { it.write(bytes) })
            ids += original
            val copied = requireNotNull(lib.create("copy.png", album, "image/png") { lib.copyTo(original, it) {} })
            ids += copied
            assertNotEquals(original, copied)
            assertArrayEquals(bytes, lib.open(copied).use { it.readBytes() })
            assertArrayEquals(bytes, lib.open(original).use { it.readBytes() })
            assertEquals(lib.sha256(original), lib.sha256(copied))
            val edited = requireNotNull(lib.create("edited.png", album, "image/png") {
                PhotoEdit.apply({ lib.open(original) }, PhotoEdit.Plan(rotate = 90, format = "png"), it)
            })
            ids += edited
            val decoded = requireNotNull(lib.open(edited).use { android.graphics.BitmapFactory.decodeStream(it) })
            try {
                assertEquals(64, decoded.width)
                assertEquals(128, decoded.height)
            } finally { decoded.recycle() }
            assertArrayEquals(bytes, lib.open(original).use { it.readBytes() })
        } finally {
            ids.forEach { context.contentResolver.delete(ContentUris.withAppendedId(volume, it), null, null) }
        }
    }

    /** Older phones: he is told so before anything is tried, and no picture appears. */
    @SdkSuppress(maxSdkVersion = 28) @Test fun anOldAndroidIsToldThatNoNewPictureCanBeMade() = kotlinx.coroutines.runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tools = PhotoTools(context).all.associateBy { it.definition.name }
        listOf("photos_copy" to """{"ids":[1],"album":"EagleTest"}""", "photos_edit" to """{"id":1,"rotate":90}""").forEach { (name, given) ->
            val answer = tools.getValue(name).execute(org.json.JSONObject(given))
            assertTrue("$name: $answer", "UNSUPPORTED" in answer && "Android 10" in answer)
        }
    }

    @SdkSuppress(minSdkVersion = 29) @Test fun invalidImageIsNotPublished() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val lib = PhotoLibrary(context)
        val album = "EagleTest-" + UUID.randomUUID().toString().take(12)
        val name = "invalid-" + UUID.randomUUID().toString() + ".png"
        assertNull(lib.create(name, album, "image/png") { it.write(byteArrayOf(1, 2, 3, 4)) })
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val args = android.os.Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.Images.Media.DISPLAY_NAME} = ?")
            putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(name))
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        val cursor = requireNotNull(context.contentResolver.query(collection, arrayOf(MediaStore.Images.Media._ID), args, null))
        cursor.use { assertEquals(0, it.count) }
    }

    @SdkSuppress(minSdkVersion = 29) @Test fun cancelledWriteLeavesNoPendingOrPublishedRow() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val lib = PhotoLibrary(context)
        val name = "cancelled-" + UUID.randomUUID().toString() + ".png"
        val thrown = runCatching {
            lib.create(name, "EagleTest", "image/png") {
                it.write(byteArrayOf(1, 2, 3))
                throw kotlinx.coroutines.CancellationException("fixture stop")
            }
        }.exceptionOrNull()
        assertTrue(thrown is kotlinx.coroutines.CancellationException)
        assertEquals("fixture stop", thrown?.message)
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val args = android.os.Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.Images.Media.DISPLAY_NAME} = ?")
            putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(name))
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
        }
        requireNotNull(context.contentResolver.query(collection, arrayOf(MediaStore.Images.Media._ID), args, null)).use {
            assertEquals(0, it.count)
        }
    }


    @Test fun allExifOrientationsAreAppliedBeforeEditWithoutChangingTheSource() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = java.io.File.createTempFile("eagle-exif-", ".jpg", context.cacheDir)
        val red = android.graphics.Color.RED
        val green = android.graphics.Color.GREEN
        val blue = android.graphics.Color.BLUE
        val yellow = android.graphics.Color.YELLOW
        val expected = listOf(
            listOf(red, green, blue, yellow), listOf(green, red, yellow, blue),
            listOf(yellow, blue, green, red), listOf(blue, yellow, red, green),
            listOf(red, blue, green, yellow), listOf(blue, red, yellow, green),
            listOf(yellow, green, blue, red), listOf(green, yellow, red, blue)
        )
        try {
            val sourceBitmap = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
            try {
                for (y in 0 until 40) for (x in 0 until 80) sourceBitmap.setPixel(x, y,
                    when { y < 20 && x < 40 -> red; y < 20 -> green; x < 40 -> blue; else -> yellow })
                source.outputStream().use { assertTrue(sourceBitmap.compress(Bitmap.CompressFormat.JPEG, 100, it)) }
            } finally { sourceBitmap.recycle() }
            for (orientation in 1..8) {
                androidx.exifinterface.media.ExifInterface(source).apply {
                    setAttribute(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, orientation.toString())
                    saveAttributes()
                }
                val before = source.readBytes()
                val out = ByteArrayOutputStream()
                val result = PhotoEdit.apply({ source.inputStream() }, PhotoEdit.Plan(format = "png"), out)
                val swap = orientation in 5..8
                assertEquals(if (swap) 40 else 80, result.width)
                assertEquals(if (swap) 80 else 40, result.height)
                val decoded = requireNotNull(android.graphics.BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size()))
                try {
                    val x = decoded.width / 4; val y = decoded.height / 4
                    val pixels = listOf(decoded.getPixel(x, y), decoded.getPixel(x * 3, y),
                        decoded.getPixel(x, y * 3), decoded.getPixel(x * 3, y * 3))
                    expected[orientation - 1].zip(pixels).forEach { (want, got) ->
                        for (shift in listOf(16, 8, 0)) assertTrue("EXIF orientation $orientation", kotlin.math.abs(
                            ((want shr shift) and 255) - ((got shr shift) and 255)) <= 30)
                    }
                } finally { decoded.recycle() }
                assertArrayEquals(before, source.readBytes())
            }
        } finally { source.delete() }
    }
}
