package org.ecangi.agent.iaaa.photos

import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30)
class PhotoDestinationAndroidTest {
    @Test fun exactMediaUriReflectsARealMovedFileAndNoOpDoesNotCountAsMove() = runBlocking {
        // Isolated fixture: other Android tests may leave the process-local Stop set.
        org.ecangi.agent.iaaa.screen.ScreenPolicy.resume()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val root = "EagleTest-" + UUID.randomUUID().toString().take(10)
        val volume = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val sourcePath = PhotoLibrary.albumPath(root)
        val destination = PhotoLibrary.albumPath("$root-verified")
        val uri = requireNotNull(resolver.insert(volume, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$root.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, sourcePath)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }))
        try {
            val image = Bitmap.createBitmap(24, 16, Bitmap.Config.ARGB_8888)
            try {
                image.eraseColor(0xff2068a0.toInt())
                requireNotNull(resolver.openOutputStream(uri)).use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally { image.recycle() }
            assertEquals(1, resolver.update(uri, ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }, null, null))
            val lib = PhotoLibrary(context)
            val before = requireNotNull(lib.moveLocation(uri))
            assertEquals(sourcePath, before.relativePath)
            assertEquals(PhotoMoveReceipt.Item.UNCONFIRMED, PhotoMoveReceipt.classify(before, before, destination, true))
            val original = requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
            // This fixture is app-owned. Perform the Android write here; production still uses its consent dialog.
            val accepted = resolver.update(uri, ContentValues().apply {
                put(MediaStore.Images.Media.RELATIVE_PATH, destination)
            }, null, null) == 1
            assertEquals(PhotoMoveReceipt.Item.MOVED, PhotoMoveReceipt.classify(before, lib.moveLocation(uri), destination, accepted))
            assertArrayEquals(original, requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() })
            val already = requireNotNull(lib.move(listOf(ContentUris.parseId(uri)), "$root-verified"))
            assertEquals(PhotoMoveReceipt.Batch(1, 0, 1, 0), already)
            val id = ContentUris.parseId(uri)
            val receipt = already.json("$root-verified", listOf(id))
            val request = JSONObject().put("album", "$root-verified").put("ids", JSONArray(listOf(id)))
            assertEquals(StepVerifier.Status.VERIFIED, StepVerifier.verify("photos_move", true, receipt, request).status)
            request.put("ids", JSONArray(listOf(id + 1)))
            assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("photos_move", true, receipt, request).status)
        } finally { resolver.delete(uri, null, null) }
    }
}
