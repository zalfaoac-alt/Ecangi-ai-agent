package org.ecangi.agent.e2e

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.IntentCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.components.OutputFileCard
import org.ecangi.agent.cleanv2.openOutput
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.documents.DocumentFiles
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** PRV-09, PRV-11, ART-18: what another app receives, and that the file lands where he chose. */
@RunWith(AndroidJUnit4::class)
class FileHandOverDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val name = "hand-over-${UUID.randomUUID()}.docx"
    private val made = File(DocumentFiles.directory(app.filesDir), name)
    private val chosen = File(app.cacheDir, "chosen-$name")
    private val bytes = ByteArray(300_000) { (it % 251).toByte() }
    private val started = ArrayList<Intent>()
    private val context: Context = object : ContextWrapper(app) {
        override fun startActivity(intent: Intent) { started += intent }
    }

    @Before fun make() { made.parentFile!!.mkdirs(); made.writeBytes(bytes) }
    @After fun remove() { made.delete(); chosen.delete() }

    /** Android's save window: it keeps the question until the test answers it. */
    private class SaveWindow : ActivityResultRegistry(), ActivityResultRegistryOwner {
        var asked: Pair<Int, Intent>? = null
        override val activityResultRegistry get() = this
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            asked = requestCode to contract.createIntent(InstrumentationRegistry.getInstrumentation().targetContext, input)
        }
    }

    private fun readable(intent: Intent, address: Uri) {
        assertTrue("may be read", intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals("nothing may be changed", 0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertEquals("content", address.scheme)
        assertArrayEquals(bytes, app.contentResolver.openInputStream(address)!!.use { it.readBytes() })
    }

    @Test fun anotherAppGetsTheWholeFileItsKindAndNoRightToChangeIt() {
        openOutput(context, made)
        val view = started.single()
        assertEquals(Intent.ACTION_VIEW, view.action)
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", view.type)
        readable(view, view.data!!)

        started.clear()
        compose.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides SaveWindow(), LocalContext provides context) { OutputFileCard(name) } }
        compose.onNodeWithContentDescription(tr("مشاركة")).performClick()
        val chooser = started.single()
        assertEquals("he chooses the app", Intent.ACTION_CHOOSER, chooser.action)
        val send = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)!!
        readable(send, IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java)!!)
    }

    @Test fun theFileLandsWhereHeChoseEvenWhenAndroidClosedEagleMeanwhile() {
        val window = SaveWindow()
        val screen = StateRestorationTester(compose)
        screen.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides window) { OutputFileCard(name) } }
        compose.onNodeWithContentDescription(tr("حفظ في الهاتف")).performClick()
        compose.waitForIdle()
        val (code, question) = window.asked!!
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, question.action)
        assertEquals("with its own name", name, question.getStringExtra(Intent.EXTRA_TITLE))

        screen.emulateSavedInstanceStateRestore()
        compose.runOnUiThread { window.dispatchResult(code, Activity.RESULT_OK, Intent().setData(Uri.fromFile(chosen))) }
        compose.waitUntil(10_000) { chosen.length() == bytes.size.toLong() }
        assertArrayEquals(bytes, chosen.readBytes())
        assertArrayEquals("the original stays", bytes, made.readBytes())
    }
}
