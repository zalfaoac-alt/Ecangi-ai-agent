package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.cleanv2.components.updateWords
import org.ecangi.agent.iaaa.diag.BuildLineage
import org.ecangi.agent.iaaa.diag.Incident
import org.ecangi.agent.iaaa.governance.UpdateCheck.Seal
import org.ecangi.agent.iaaa.governance.UpdateCheck.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** SEC-22: an update is judged by its signature first, then by the history it was built from. */
class UpdateCheckTest {
    private val a = "a".repeat(12); private val b = "b".repeat(12); private val c = "c".repeat(12);
        private val x = "d".repeat(12)
    private fun line(vararg shas: String) = BuildLineage("refs/heads/any", linkedSetOf(*shas))
    private val mine = Seal("eagle", setOf("KEY"), 10, line(b, a))

    @Test fun aNewerFileIsKnownByItsHistoryEvenWithTheSameNumber() {
        assertEquals(Verdict.NEWER, UpdateCheck.judge(mine, mine.copy(lineage = line(c, b, a))))
        assertEquals(Verdict.SAME, UpdateCheck.judge(mine, mine))
        assertEquals(Verdict.OLDER, UpdateCheck.judge(mine, mine.copy(lineage = line(a))))
        assertEquals(Verdict.NEWER, UpdateCheck.judge(mine, mine.copy(version = 11)))
        assertEquals(Verdict.OLDER, UpdateCheck.judge(mine, mine.copy(version = 9, lineage = line(c, b, a))))
    }

    @Test fun whatCannotBeKnownIsSaid() {
        assertEquals(Verdict.UNKNOWN_LINE, UpdateCheck.judge(mine, mine.copy(lineage = line(x, a))))
        assertEquals(Verdict.UNKNOWN_LINE, UpdateCheck.judge(mine, mine.copy(lineage = null)))
        assertEquals(Verdict.UNKNOWN_LINE, UpdateCheck.judge(mine.copy(lineage = null), mine))
    }

    @Test fun anotherSignatureIsRefusedWhateverTheFileSaysOfItself() {
        val newest = mine.copy(version = 99, lineage = line(c, b, a))
        assertEquals(Verdict.OTHER_SIGNER, UpdateCheck.judge(mine, newest.copy(signers = setOf("OTHER"))))
        assertEquals(Verdict.OTHER_SIGNER, UpdateCheck.judge(mine.copy(signers = emptySet()), newest))   // fails closed
        assertEquals(Verdict.OTHER_SIGNER, UpdateCheck.judge(mine.copy(signers = setOf("KEY", "SECOND")), newest))
        assertEquals(Verdict.UNREADABLE, UpdateCheck.judge(mine, newest.copy(signers = emptySet())))
        assertEquals(Verdict.UNREADABLE, UpdateCheck.judge(mine, null))
        assertEquals(Verdict.OTHER_APP, UpdateCheck.judge(mine, newest.copy(app = "bank")))
        // a key passed on by the old one
        assertEquals(Verdict.NEWER, UpdateCheck.judge(mine, newest.copy(signers = setOf("KEY", "NEXT"))))
    }

    @Test fun aChangeUnderEagleIsRecordedAndAProperUpdateIsNot() {
        assertNull(UpdateCheck.changed(mine, mine))
        assertNull(UpdateCheck.changed(mine, mine.copy(lineage = line(c, b, a))))
        assertEquals(Incident.Severity.P1, UpdateCheck.changed(mine, mine.copy(signers = setOf("OTHER")))!!.severity)
        assertEquals("older-version", UpdateCheck.changed(mine, mine.copy(lineage = line(a)))!!.rule)
    }

    @Test fun theHistoryIsReadFromTheFileItself() {
        val apk = File.createTempFile("eagle", ".apk")
        try {
            ZipOutputStream(apk.outputStream()).use { it.putNextEntry(ZipEntry("assets/" + BuildLineage.ASSET))
                it.write("ref=refs/heads/x\n$c\n$b\n".toByteArray()) }
            assertEquals(listOf(c, b), UpdateCheck.lineage(apk)!!.shas.toList())
            apk.writeText("not an app")
            assertNull(UpdateCheck.lineage(apk))
        } finally { apk.delete() }
    }

    @Test fun aFileWithoutEndIsStopped() {
        val out = ByteArrayOutputStream()
        UpdateCheck.limited(ByteArrayInputStream(ByteArray(10)), out, 10)
        assertEquals(10, out.size())
        assertThrows(IOException::class.java) { UpdateCheck.limited(ByteArrayInputStream(ByteArray(11)), out, 10) }
    }

    @Test fun everyAnswerHasItsOwnWords() = assertEquals(Verdict.entries.size,
        Verdict.entries.map(::updateWords).toSet().size)
}
