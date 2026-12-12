package org.ecangi.agent.e2e

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.components.PhotoPreview
import org.ecangi.agent.cleanv2.components.PhotoPreviewLoader
import org.ecangi.agent.cleanv2.components.PhotoWorkspacePanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * Real Android media and ContentResolver thumbnails. Only ACTION_PICK_IMAGES result delivery is
 * substituted so CI doesn't depend on a version-specific external picker screen.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class PhotoWorkspaceAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun injectPickerResult(selection: () -> List<Uri>) {
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?
            ) {
                assertTrue(contract is ActivityResultContracts.PickMultipleVisualMedia)
                assertEquals(ActivityResultContracts.PickVisualMedia.ImageOnly, (input as PickVisualMediaRequest).mediaType)
                dispatchResult(requestCode, selection())
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        compose.runOnUiThread {
            compose.activity.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    MaterialTheme { PhotoWorkspacePanel() }
                }
            }
        }
    }

    private fun awaitLabel(label: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun openAndChoose() {
        compose.onNodeWithTag("eagle-photo-workspace-drawer").performClick()
        compose.onNodeWithTag("eagle-photo-preview-pick").performClick()
    }

    @Test fun showsAThumbnailOfTheSelectedMediaStoreImageAndClearsWithoutMutatingIt() {
        val fixture = createMediaImage()
        val resolver = context.contentResolver
        try {
            val originalBytes = checkNotNull(resolver.openInputStream(fixture)).use { it.readBytes() }
            val selection = AtomicReference(listOf(fixture))
            injectPickerResult { selection.get() }
            openAndChoose()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("eagle-photo-preview-ready").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("eagle-photo-preview-ready").assertIsDisplayed()
            EmulatorEvidence.capture("workspace_selected_real_media")
            compose.onNodeWithTag("eagle-photo-preview-clear").performClick()
            compose.onNodeWithTag("eagle-photo-preview-grid").assertDoesNotExist()

            selection.set(emptyList())
            compose.onNodeWithTag("eagle-photo-preview-pick").performClick()
            val cancelled = context.getString(R.string.photo_workspace_cancelled)
            awaitLabel(cancelled)
            compose.onNodeWithText(cancelled).assertIsDisplayed()
            compose.onNodeWithTag("eagle-photo-preview-ready").assertDoesNotExist()

            val bytesAfterPreview = checkNotNull(resolver.openInputStream(fixture)).use { it.readBytes() }
            assertTrue("read-only preview must not modify bytes", bytesAfterPreview.contentEquals(originalBytes))
        } finally {
            resolver.delete(fixture, null, null)
        }
    }

    @Test fun deletedMediaIsNotPresentedAsAnImage() {
        val fixture = createMediaImage()
        context.contentResolver.delete(fixture, null, null)
        injectPickerResult { listOf(fixture) }
        openAndChoose()
        // MediaProvider may report access revoked or a missing item; it may not show a success tile.
        val missing = listOf(
            context.getString(R.string.photo_workspace_unreadable),
            context.getString(R.string.photo_workspace_access_unavailable)
        )
        compose.waitUntil(15_000) {
            missing.any { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
        }
        compose.onNodeWithTag("eagle-photo-preview-ready").assertDoesNotExist()
    }

    @Test fun thumbnailLoaderUsesBoundedActualPixels() = runBlocking {
        val fixture = createMediaImage()
        try {
            val result = PhotoPreviewLoader.load(context.contentResolver, fixture)
            assertTrue("expected decoded MediaStore thumbnail, received: $result", result is PhotoPreview.Ready)
            val preview = result as PhotoPreview.Ready
            assertTrue(preview.image.width in 1..PhotoPreviewLoader.MAX_SIDE)
            assertTrue(preview.image.height in 1..PhotoPreviewLoader.MAX_SIDE)
            val copy = checkNotNull(preview.image.copy(Bitmap.Config.ARGB_8888, false))
            try {
                val middle = copy.getPixel(copy.width / 2, copy.height / 2)
                assertTrue(Color.red(middle) > 180 && Color.green(middle) < 100 && Color.blue(middle) < 100)
            } finally {
                copy.recycle()
            }
        } finally {
            context.contentResolver.delete(fixture, null, null)
        }
    }

    @Test fun providerThumbnailCanBeLargerThanRequestedWithoutLosingAspectRatioOrPixels() {
        val thumbnail = Bitmap.createBitmap(512, 256, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.RED)
        }
        val result = PhotoPreviewLoader.fitProviderThumbnail(thumbnail)
        assertTrue("expected bounded resize: $result", result is PhotoPreview.Ready)
        val resized = (result as PhotoPreview.Ready).image
        try {
            assertEquals(320, resized.width)
            assertEquals(160, resized.height)
            assertEquals(Color.RED, resized.getPixel(100, 100))
            assertTrue(thumbnail.isRecycled)
        } finally {
            resized.recycle()
        }

        val excessive = Bitmap.createBitmap(641, 1, Bitmap.Config.ARGB_8888)
        assertEquals(PhotoPreview.Unavailable.UNREADABLE, PhotoPreviewLoader.fitProviderThumbnail(excessive))
        assertTrue(excessive.isRecycled)
    }

    private fun createMediaImage(): Uri {
        val resolver = context.contentResolver
        val target = checkNotNull(resolver.insert(
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "eagle-preview-${UUID.randomUUID()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/EagleAcceptance")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        ))
        val bitmap = Bitmap.createBitmap(1024, 650, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.rgb(220, 32, 28))
            checkNotNull(resolver.openOutputStream(target, "w")).use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            check(resolver.update(target, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) == 1)
            return target
        } catch (error: Exception) {
            resolver.delete(target, null, null)
            throw error
        } finally {
            bitmap.recycle()
        }
    }
}
