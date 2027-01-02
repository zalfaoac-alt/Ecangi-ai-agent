package org.ecangi.agent.iaaa.projects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProjectStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun store() = ProjectStore(File(tmp.root, "projects.json"))

    @Test fun aProjectResumesWithItsStateDecisionsAndPendingActions() {
        val s = store()
        val p = s.create("مستودع زوق", "دراسة جدوى لمستودع أدوية", now = 1)
        s.setState(p.id, "اخترنا موقعين، ناطرين الأسعار", now = 2)
        s.addEntry(p.id, "decision", "الإيجار لا يتجاوز 20000 دولار سنوياً", now = 3)
        val a = s.addEntry(p.id, "action", "اطلب عرض سعر من المالك", due = "2026-12-05", now = 4)!!
        s.setState(p.id, "وصل عرض واحد", now = 5)
        val again = ProjectStore(File(tmp.root, "projects.json")).find("مستودع")!!
        val brief = ProjectStore.brief(again)
        assertTrue(brief.contains("وصل عرض واحد")); assertTrue(brief.contains("20000"));
            assertTrue(brief.contains("اطلب عرض سعر"))
        assertEquals("اخترنا موقعين، ناطرين الأسعار", again.history.single().second)   // earlier state kept
        s.markAction(p.id, a.id, ProjectStore.ActionState.VERIFIED, now = 6)
        s.markAction(p.id, a.id, ProjectStore.ActionState.EXECUTED, now = 7)      // never goes backwards
        assertEquals(ProjectStore.ActionState.VERIFIED, s.find("مستودع")!!.entries.first { it.id == a.id }.state)
    }

    @Test fun secretsAndUnknownKindsAreRefused() {
        val s = store(); val p = s.create("X", "y")
        assertNull(s.addEntry(p.id, "note", "password: hunter2"))
        assertTrue(runCatching { s.addEntry(p.id, "weird", "z") }.isFailure)
    }

    @Test fun lookupsAreNeverAmbiguousAndBackupsMerge() {
        val s = store()
        s.create("مستودع زوق", "a", now = 1); s.create("مستودع جبيل", "b", now = 1)
        assertNull(s.find("")); assertNull(s.find("مستودع"))              // two match: ask, don't guess
        assertEquals("مستودع جبيل", s.find("جبيل")!!.name)
        val other = ProjectStore(File(tmp.root, "other.json")); other.create("مشروع جديد", "c", now = 5)
        val arr = org.json.JSONArray().apply { other.all().forEach { put(ProjectStore.encode(it)) } }
        assertEquals(1, s.mergeFrom(arr)); assertEquals(3, s.all().size)
    }

    @Test fun mergingABackupKeepsEntriesFromBothSides() {
        val s = store()
        val p = s.create("مشروع الموقع", "a", now = 1)
        s.addEntry(p.id, "decision", "قرار محلي فقط", now = 2)
        val arr = org.json.JSONArray().put(ProjectStore.encode(p.copy(state = "أحدث", updated = 9,
            entries = listOf(ProjectStore.Entry("e-remote", "decision", "قرار من النسخة", 8)))))
        assertEquals(1, s.mergeFrom(arr))
        val merged = s.find("مشروع الموقع")!!
        assertEquals("أحدث", merged.state)
        assertTrue(merged.entries.any { it.text == "قرار محلي فقط" });
            assertTrue(merged.entries.any { it.text == "قرار من النسخة" })
        assertEquals(0, s.mergeFrom(arr))                                    // same backup twice changes nothing
    }
}
