package org.ecangi.agent.iaaa.notice

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeSweptTest {
    /** Another app must not be able to mark his notices as seen. */
    @Test fun theReceiverIsClosedToOtherApps() {
        val manifest = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "src/main/AndroidManifest.xml") }.first { it.isFile }.readText()
        val entry = Regex("<receiver[^>]*NoticeSwept[^>]*>").find(manifest)?.value.orEmpty()
        assertTrue(entry, entry.contains("android:exported=\"false\""))
    }
}
