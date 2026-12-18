package org.ecangi.agent.iaaa.photos

import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.Random
import java.util.UUID

/**
 * The photo tools against the real MediaStore with throwaway app-owned images (PFI gates P13-P17, P19, P20, P23).
 * Android's own consent dialogs (trash, restore, move), the share sheet and the accessibility service cannot be
 * driven on a CI emulator; those gates stay in the owner's phone round.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30)
class PhotoToolsDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver get() = context.contentResolver
    private val volume: Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val root = "EagleTest-" + UUID.randomUUID().toString().take(10)
    private val made = mutableListOf<Uri>()
    private val tools: Map<String, NativeTool> by lazy { PhotoTools(context).all.associateBy { it.definition.name } }

    @Before fun fresh() { ScreenPolicy.resume() }

    @After fun clean() {
        ScreenPolicy.resume()
        made.forEach { runCatching { resolver.delete(it, null, null) } }
        runCatching {
            resolver.query(volume, arrayOf(MediaStore.Images.Media._ID), "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?",
                arrayOf("Pictures/$root%"), null)?.use { c -> while (c.moveToNext()) resolver.delete(ContentUris.withAppendedId(volume, c.getLong(0)), null, null) }
        }
    }

    private fun run(tool: String, args: JSONObject = JSONObject()): JSONObject = runBlocking { JSONObject(tools.getValue(tool).execute(args)) }

    private fun insert(name: String, album: String, bytes: ByteArray, mime: String = "image/png"): Long {
        val uri = requireNotNull(resolver.insert(volume, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, PhotoLibrary.albumPath(album))
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }))
        made += uri
        requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        return ContentUris.parseId(uri)
    }

    private fun png(w: Int, h: Int, horizontal: Boolean = true): ByteArray {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint()
        for (i in 0 until (if (horizontal) w else h)) {
            val shade = 255 * i / ((if (horizontal) w else h) - 1)
            paint.color = Color.rgb(shade, 80, 255 - shade)
            if (horizontal) canvas.drawRect(i.toFloat(), 0f, i + 1f, h.toFloat(), paint)
            else canvas.drawRect(0f, i.toFloat(), w.toFloat(), i + 1f, paint)
        }
        return ByteArrayOutputStream().also { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)); bitmap.recycle() }.toByteArray()
    }

    private fun jpeg(w: Int, h: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xff3070b0.toInt()) }
        return ByteArrayOutputStream().also { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)); bitmap.recycle() }.toByteArray()
    }

    private fun inAlbum(album: String): List<JSONObject> {
        val found = run("photos_find", JSONObject().put("album", album).put("limit", 200)).getJSONArray("photos")
        return (0 until found.length()).map { found.getJSONObject(it) }
    }

    @Test fun p13PagingReportsTheScopeAndHandsOutEveryRemainingPage() {
        repeat(7) { insert("p13-$it.png", root, png(40 + it, 30)) }
        val first = run("photos_find", JSONObject().put("album", root).put("limit", 3))
        assertEquals(7, first.getInt("total"))
        assertEquals(3, first.getInt("shown"))
        assertTrue(first.getBoolean("more_results"))
        assertEquals(3, first.getInt("next_offset"))
        assertTrue(first.getString("coverage_note").isNotBlank())
        assertTrue(first.has("access_scope"))
        val second = run("photos_find", JSONObject().put("album", root).put("limit", 3).put("offset", 3))
        assertEquals(3, second.getInt("shown"))
        val last = run("photos_find", JSONObject().put("album", root).put("limit", 3).put("offset", 6))
        assertEquals(1, last.getInt("shown"))
        assertFalse(last.getBoolean("more_results"))
        assertTrue(last.isNull("next_offset"))
        val albums = run("photos_albums").getJSONArray("albums")
        assertTrue((0 until albums.length()).any { albums.getJSONObject(it).getString("album") == root && albums.getJSONObject(it).getInt("count") == 7 })
    }

    @Test fun p14ExactDuplicatesAreGroupedByContentAndNothingIsDeleted() {
        val same = png(64, 48)
        val a = insert("dup-a.png", root, same)
        val b = insert("dup-b.png", root, same)
        val other = insert("other.png", root, png(64, 48, horizontal = false))
        val report = run("photos_duplicates", JSONObject().put("album", root).put("similar", false))
        assertEquals(report.getInt("of"), report.getInt("checked"))
        assertTrue(report.getBoolean("complete_scan"))
        val groups = report.getJSONArray("groups")
        val ids = (0 until groups.length()).map { g ->
            val photos = groups.getJSONObject(g).getJSONArray("photos")
            (0 until photos.length()).map { photos.getJSONObject(it).getLong("id") }.toSet()
        }
        assertTrue(ids.any { it == setOf(a, b) })
        assertTrue(ids.none { other in it })
        assertEquals(1, report.getInt("extra_copies"))
        assertEquals(3, inAlbum(root).size)
    }

    @Test fun p15AFileOverTwentyMiBIsCopiedByteForByteAndAnEditKeepsItsAspectRatio() {
        // A real JPEG followed by trailing bytes: decoders stop at the end marker, the file is still over 20 MiB.
        val head = jpeg(64, 48)
        val big = head + ByteArray(21 * 1024 * 1024 - head.size).also { Random(7).nextBytes(it) }
        val source = insert("big.jpg", root, big, "image/jpeg")
        val copied = run("photos_copy", JSONObject().put("ids", JSONArray(listOf(source))).put("album", "$root-copy"))
        assertEquals(1, copied.getInt("copied"))
        val item = copied.getJSONArray("items").getJSONObject(0)
        assertEquals("VERIFIED", item.getString("status"))
        val lib = PhotoLibrary(context)
        val newId = item.getLong("new_id")
        assertEquals(lib.sha256(source), lib.sha256(newId))
        assertEquals(big.size.toLong(), lib.all().first { it.id == newId }.size)

        val picture = insert("edit-me.png", root, png(400, 200))
        val before = lib.sha256(picture)
        val rotated = run("photos_edit", JSONObject().put("id", picture).put("rotate", 90))
        assertEquals("200x400", rotated.getString("pixels"))
        assertEquals("unchanged", rotated.getString("original"))
        val shrunk = run("photos_edit", JSONObject().put("id", picture).put("max_side", 100))
        assertEquals("100x50", shrunk.getString("pixels"))
        assertEquals(before, lib.sha256(picture))
        assertTrue(rotated.getLong("new_id") != picture && lib.sha256(rotated.getLong("new_id")) != before)
    }

    @Test fun p16AnUndecodablePictureNeverBecomesACreatedEditedImage() {
        val broken = insert("broken.png", root, ByteArray(2048).also { Random(3).nextBytes(it) })
        val editsBefore = run("photos_find", JSONObject().put("album", "Eagle edits").put("limit", 200)).getInt("total")
        val result = run("photos_edit", JSONObject().put("id", broken).put("rotate", 90))
        assertFalse(result.has("new_id"))
        assertFalse(result.optBoolean("readback", false))
        val editsAfter = run("photos_find", JSONObject().put("album", "Eagle edits").put("limit", 200)).getInt("total")
        assertEquals(editsBefore, editsAfter)
    }

    @Test fun p17AnUnknownIdStopsTheWholeRequestBeforeAnythingIsDispatched() {
        val real = insert("real.png", root, png(30, 20))
        val unknown = real + 987_654_321L
        val copy = run("photos_copy", JSONObject().put("ids", JSONArray(listOf(real, unknown))).put("album", "$root-mixed"))
        assertFalse(copy.has("copied"))
        assertTrue(copy.toString().contains(unknown.toString()))
        assertEquals(0, run("photos_find", JSONObject().put("album", "$root-mixed")).getInt("total"))
        val edit = run("photos_edit", JSONObject().put("id", unknown).put("rotate", 90))
        assertFalse(edit.has("new_id"))
        val trash = run("photos_trash", JSONObject().put("ids", JSONArray(listOf(real, unknown))))
        assertFalse(trash.has("trashed"))
        assertEquals(1, inAlbum(root).size)
        val share = run("photos_share", JSONObject().put("ids", JSONArray(listOf(unknown))))
        assertFalse(share.has("opened"))
    }

    @Test fun p19EveryPermissionRowMapsToTheRightScopeAndTheToolStatesIt() {
        assertEquals(PhotoLibrary.Access.FULL, PhotoLibrary.classifyAccess(33, full = true, selected = false))
        assertEquals(PhotoLibrary.Access.FULL, PhotoLibrary.classifyAccess(34, full = true, selected = true))
        assertEquals(PhotoLibrary.Access.SELECTED, PhotoLibrary.classifyAccess(34, full = false, selected = true))
        assertEquals(PhotoLibrary.Access.OWNED_ONLY, PhotoLibrary.classifyAccess(34, full = false, selected = false))
        assertEquals(PhotoLibrary.Access.OWNED_ONLY, PhotoLibrary.classifyAccess(33, full = false, selected = true))
        assertEquals(PhotoLibrary.Access.DENIED, PhotoLibrary.classifyAccess(28, full = false, selected = false))
        insert("scope.png", root, png(20, 20))
        val found = run("photos_find", JSONObject().put("album", root))
        val scope = PhotoLibrary.Access.valueOf(found.getString("access_scope"))
        assertEquals(scope == PhotoLibrary.Access.FULL, found.getBoolean("full_library_access"))
        if (scope != PhotoLibrary.Access.FULL) assertTrue(found.getString("coverage_note").contains("zero results does not establish"))
    }

    @Test fun p20PhotoDescriptionSendsNothingWithoutTheForegroundApproval() {
        val id = insert("describe.png", root, png(20, 20))
        val result = run("photos_describe", JSONObject().put("ids", JSONArray(listOf(id))).put("question", "what is this"))
        assertFalse(result.has("observations"))
        assertTrue(result.toString().contains("PERMISSION_DENIED"))
    }

    @Test fun p23StopEndsACopyBeforeItCreatesAnything() {
        val id = insert("stop.png", root, png(30, 30))
        ScreenPolicy.stopAll()
        try {
            runBlocking { tools.getValue("photos_copy").execute(JSONObject().put("ids", JSONArray(listOf(id))).put("album", "$root-stop")) }
            fail("Stop must cancel the copy")
        } catch (e: CancellationException) {
            assertNotNull(e)
        } finally { ScreenPolicy.resume() }
        assertEquals(0, run("photos_find", JSONObject().put("album", "$root-stop")).getInt("total"))
        assertEquals(1, inAlbum(root).size)
    }
}
