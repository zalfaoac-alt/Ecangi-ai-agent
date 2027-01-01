package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class StorageRecoveryTest {
    @Test fun theOwnerIsToldInHisLanguage() {
        val file = java.io.File.createTempFile("told", ".json").apply { writeText("{") }
        org.ecangi.agent.cleanv2.speaking("ar") {
            StorageRecovery.takeNotes()
            StorageRecovery.moveAside(file, org.ecangi.agent.cleanv2.tr("ملف الذاكرة"), now = 7L)!!.delete()
            assertTrue(StorageRecovery.takeNotes().single().startsWith("تعذّرت قراءة ملف الذاكرة. حُفظ باسم "))
        }
    }

    @Test fun damagedFileIsKeptUnderANewNameAndReportedOnce() {
        val dir = Files.createTempDirectory("recovery").toFile()
        val file = java.io.File(dir, "chat_sessions.json").apply { writeText("{broken") }
        StorageRecovery.takeNotes()
        val kept = StorageRecovery.moveAside(file, "The chat history file", now = 42L)!!
        assertFalse(file.exists())
        assertEquals("chat_sessions.json.damaged-42", kept.name)
        assertEquals("{broken", kept.readText())
        assertTrue(StorageRecovery.takeNotes().single().contains("chat_sessions.json.damaged-42"))
        assertTrue(StorageRecovery.takeNotes().isEmpty())
        assertNull(StorageRecovery.moveAside(file, "Missing"))
        dir.deleteRecursively()
    }

    @Test fun nothingSetAsideBeforeIsEverReplaced() {
        val dir = Files.createTempDirectory("aside").toFile()
        val kept = java.io.File(dir, "memory.json.damaged-42").apply { writeText("first") }
        val file = java.io.File(dir, "memory.json").apply { writeText("second") }
        org.junit.Assert.assertThrows(org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged::class.java) {
            org.ecangi.agent.iaaa.deepmemory.SecureJson.moveAside(file, ".damaged-42")
        }
        assertEquals("first", kept.readText())
        assertEquals("second", file.readText())
        org.ecangi.agent.iaaa.deepmemory.SecureJson.retireLegacy(file, ".damaged-42")
        assertEquals("first", kept.readText())
        assertEquals("second", file.readText())
        dir.deleteRecursively()
    }

    @Test fun aTimeAlreadyUsedForAnyPartIsNotUsedAgain() {
        val dir = Files.createTempDirectory("times").toFile()
        val file = java.io.File(dir, "a.db")
        java.io.File(dir, "a.db.kept-7").writeText("x")
        java.io.File(dir, "a.db-wal.kept-8").writeText("x")
        assertEquals(8L, StorageRecovery.freeTime(file, ".kept-", 7))
        assertEquals(9L, StorageRecovery.freeTime(file, ".kept-", 7, listOf("", "-wal")))
        dir.deleteRecursively()
    }

    @Test fun atomicWriteReplacesWholeContentAndLeavesNoTemporaryFiles() {
        val dir = Files.createTempDirectory("atomic").toFile()
        val file = java.io.File(dir, "memory.json")
        StorageRecovery.writeAtomically(file, "[1]")
        StorageRecovery.writeAtomically(file, "[1,2]")
        assertEquals("[1,2]", file.readText())
        assertEquals(listOf("memory.json"), dir.list()!!.toList())
        dir.deleteRecursively()
    }
}
