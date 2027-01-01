package org.ecangi.agent.iaaa.governance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * SEC-02, 05, 10, 15, 16: what Eagle asks of the phone and leaves open to other apps, read from the files the app is
 * built from. A new permission, an open component, unencrypted traffic or a wider shared folder has to change this
 * list,
 * so none of them can arrive unnoticed.
 */
class AppSurfaceTest {
    private val main = File("src/main")
    private fun xml(path: String): Element = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
        File(main, path)).documentElement
    private fun Element.all(tag: String) = getElementsByTagName(tag).let { found ->
        (0 until found.length).map { found.item(it) as Element } }
    private val manifest = xml("AndroidManifest.xml")
    private fun Element.a(name: String) = getAttribute("android:$name")

    @Test fun nothingLeavesUnencryptedAndNoCopyGoesToACloudByItself() {
        val app = manifest.all("application").single()
        assertEquals("false", app.a("usesCleartextTraffic"))
        assertEquals("no other rule reopens it", "", app.a("networkSecurityConfig"))
        assertEquals("false", app.a("allowBackup"))
        for (place in xml("res/xml/data_extraction_rules.xml").let {
            it.all("cloud-backup") + it.all("device-transfer") }) {
            assertTrue(place.all("include").isEmpty())
            assertTrue(setOf("root", "file", "database", "sharedpref", "external").all { d ->
                place.all("exclude").any { it.getAttribute("domain") == d } })
        }
    }

    @Test fun eagleAsksForThesePermissionsOnly() {
        assertEquals(setOf("SET_ALARM", "READ_CALENDAR", "RECORD_AUDIO", "READ_CONTACTS", "INTERNET",
            "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_DATA_SYNC", "HIDE_OVERLAY_WINDOWS",
            "POST_NOTIFICATIONS", "USE_EXACT_ALARM", "SCHEDULE_EXACT_ALARM", "RECEIVE_BOOT_COMPLETED",
            "READ_MEDIA_IMAGES",
            "READ_MEDIA_VISUAL_USER_SELECTED", "READ_EXTERNAL_STORAGE"),
            manifest.all("uses-permission").map { it.a("name").substringAfterLast('.') }.toSet())
    }

    @Test fun otherAppsCanOpenOnlyTheChatAndAndroidAloneTheListener() {
        val open = listOf("activity", "service", "receiver", "provider").flatMap { manifest.all(it) }.filter { part ->
            part.a("exported") == "true" || (part.a("exported").isEmpty() && part.all("intent-filter").isNotEmpty()) }
        assertEquals(setOf("CleanChatActivity" to "",
            "EagleNotificationListener" to "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"),
            open.map { it.a("name").substringAfterLast('.') to it.a("permission") }.toSet())
    }

    @Test fun onlyFilesMadeForHimCanBeShared() {
        assertEquals(setOf("files-path:agent_outputs/", "files-path:documents/created/", "cache-path:camera/"),
            xml("res/xml/file_paths.xml").let { root -> listOf("files-path", "cache-path", "root-path", "external-path",
            "external-files-path")
                .flatMap { tag -> root.all(tag).map { tag + ":" + it.getAttribute("path") } } }.toSet())
    }

    /** The phone's log can be read over a cable: his words, keys and results never go there. */
    @Test fun theLogCarriesNoContent() {
        val lines = File(main, "java").walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
            file.readLines().filter { Regex("""\bLog\.[deiwv]\(|\bprintln\(|printStackTrace\(""").containsMatchIn(it) }.map { file.name to it.trim() } }.toList()
        val suspicious = lines.filter { (_, line) -> Regex(
            "(?i)\\b(key|token|password|secret|prompt|question|answer|content|body|message|text)\\b")
            .containsMatchIn(line.replace(Regex("\"[^\"$]*\""), "")) }
        assertEquals(emptyList<Pair<String, String>>(), suspicious)
        assertTrue("the scan finds the known lines", lines.size >= 8)
    }
}
