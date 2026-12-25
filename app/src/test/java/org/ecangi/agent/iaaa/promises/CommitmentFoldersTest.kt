package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFiles.Holding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** CM-02 of Dot's audit: a blocked folder keeps everything in it closed, whatever way it is reached. */
class CommitmentFoldersTest {
    private val storage = "com.android.externalstorage.documents"
    private fun holds(outer: String, inner: String) = CommitmentFolders.holds(outer, inner)

    @Test fun thePhoneStorageIsComparedByItsPath() {
        assertEquals(Holding.YES, holds("$storage:primary:Work", "$storage:primary:Work/Private/Payroll"))
        assertEquals("the storage ignores case", Holding.YES, holds("$storage:primary:work", "$storage:primary:Work/A"))
        assertEquals(Holding.YES, holds("$storage:primary:", "$storage:primary:Anything"))
        assertEquals(Holding.YES, holds("$storage:primary:Documents/Tax", "$storage:home:Tax/2026"))
        assertEquals(Holding.NO, holds("$storage:primary:Work", "$storage:primary:Workshop"))
        assertEquals(Holding.NO, holds("$storage:primary:Work/Private", "$storage:primary:Work"))
        assertEquals(Holding.NO, holds("$storage:primary:Work", "$storage:1A2B-3C4D:Work"))
    }

    @Test fun anotherViewOfTheSameStorageIsNotTrusted() {
        assertEquals(Holding.UNKNOWN, holds("$storage:primary:Download",
            "com.android.providers.downloads.documents:msd:12"))
        assertEquals(Holding.NO, holds("$storage:primary:Work", "com.google.android.apps.docs.storage:acc=1;doc=2"))
        val drive = "com.google.android.apps.docs.storage"
        assertEquals(Holding.LOOK, holds("$drive:1", "$drive:2"))
    }

    private fun dir(id: String) = CommitmentFiles.Entry(id, id, id, true, 0, 0)

    private fun covers(children: (String) -> List<CommitmentFiles.Entry>?, wanted: String) =
        CommitmentFolders(object : CommitmentFiles.Tree {
            override fun root(picked: String) = dir(picked)
            override fun children(picked: String, folder: CommitmentFiles.Entry) = children(folder.id)
            override fun copy(entry: CommitmentFiles.Entry, target: File) = error("no file is opened")
        }).covers(mapOf("top" to dir("top")), dir(wanted))

    @Test fun whereNamesDoNotTellTheBlockedFolderIsWalkedThrough() {
        val tree = mapOf("top" to listOf(dir("a")), "a" to listOf(dir("b"), dir("top")), "b" to emptyList())
        assertEquals(true, covers(tree::get, "b"))
        assertEquals(false, covers(tree::get, "elsewhere"))
        assertNull("a part that cannot be listed", covers({ if (it == "b") null else tree[it] }, "elsewhere"))
        var next = 0
        assertNull("without end", covers({ listOf(dir("n${next++}"), dir("n${next++}")) }, "elsewhere"))
    }
}
