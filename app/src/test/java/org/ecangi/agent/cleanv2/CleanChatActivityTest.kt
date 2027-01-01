package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** ATT-12: what other apps may hand to Eagle's window, as the installed app declares it. */
class CleanChatActivityTest {
    private fun Element.all(tag: String) = getElementsByTagName(tag).let { n ->
        (0 until n.length).map { n.item(it) as Element } }
    private fun Element.android(name: String) = getAttribute("android:$name")

    @Test fun oneOrSeveralFilesOfEveryReadableKindMayBeShared() {
        val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
            File("src/main/AndroidManifest.xml"))
        val window = manifest.documentElement.all("activity")
            .single { it.android("name").endsWith(CleanChatActivity::class.java.simpleName) }
        assertEquals("a second share comes to the same window", "singleTask", window.android("launchMode"))
        val share = window.all("intent-filter").single { f ->
            f.all("action").any { it.android("name").endsWith(".SEND") } }
        assertTrue(share.all("action").any { it.android("name") == "android.intent.action.SEND_MULTIPLE" })
        val types = share.all("data").map { it.android("mimeType") }
        assertTrue(types.containsAll(listOf("image/*", "audio/*", "text/*")))
        types.filter { '*' !in it }.forEach { assertTrue(it, AttachmentKinds.endingFor(it) != null) }
    }
}
