package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import javax.crypto.spec.SecretKeySpec

/** Six real merge-store ports under restore journal. In-process injected interruption, not physical power loss. */
class RestoreSixStoreCutpointWitnessTest {
    @get:Rule val tmp=TemporaryFolder()
    private val backup="synthetic composite archive".toByteArray()
    private val day=LocalDate.parse("2026-12-09")
    private val dayValue=UsageLedger.Day(1,10,4,5)
    private val source=SourceLedger.Entry("source","https://example.invalid/fixture",1,200,"d".repeat(64),3)
    private val note=SovereignMemory.Entry("note","city","Fixture city",1L)
    private val snapshot=SovereignMemory.Snapshot(listOf(note),emptyList())
    private fun f(name:String)=File(tmp.root,name)
    private fun memory()=SovereignMemory(MemoryStore(f("notes.json")),MemoryStore(f("trash.json")))
    private fun journal()=MemoryRestoreJournal(f("progress"),6,true)
    @Before fun setup() {
        DeviceKey.override={SecretKeySpec(ByteArray(32){65},"AES")}
        SecureJson.vault=null;SecureJson.unavailableRoot=null;SecureJson.vaultAuthority=false
        SecureJson.vaultDamaged=false;SecureJson.vaultForeign=false;SecureJson.unresolved=emptySet()
        SecureJson.acknowledgedAt=0;SecureJson.restoring=false;SecureJson.restoreHeld=false
    }
    @After fun cleanup() {DeviceKey.override=null;DeviceKey.resetForTests()
        SecureJson.recovered=null;SecureJson.setAside=null}

    private fun stages(calls: MutableList<Int>,cut:Int=-1, before:Boolean=false): List<suspend ()->Unit> =
        (0..5).map { i -> suspend {
            calls+=i
            if(i==cut&&before) error("fixture before stage")
            when(i) {
                0 -> FactStore(f("facts.json")).mergeFrom(
                    JSONArray("""[{"id":"f","text":"Fixture preference","updated":1}]"""))
                1 -> SessionSummaries(f("summaries.json")).mergeFrom(
                    JSONObject("""{"s":{"covered":2,"text":"Synthetic summary"}}"""))
                2 -> ProjectStore(f("projects.json")).mergeFrom(
                    JSONArray("""[{"id":"p","name":"Synthetic project","updated":1}]"""))
                3 -> SourceLedger(tmp.root).mergeFrom(listOf(source))
                4 -> UsageLedger(f("usage.json")).mergeDays(mapOf(day to dayValue))
                5 -> memory().mergeBackup(snapshot)
            }
            if(i==cut&&!before) error("fixture after store write before checkpoint")
        }}
    private suspend fun verify() {
        assertEquals("Fixture preference",FactStore(f("facts.json")).all().single().text)
        assertEquals("Synthetic summary",SessionSummaries(f("summaries.json")).get("s")?.text)
        assertEquals("Synthetic project",ProjectStore(f("projects.json")).all().single().name)
        assertEquals(listOf(source),SourceLedger(tmp.root).list())
        assertEquals(dayValue,UsageLedger(f("usage.json")).day(day))
        assertEquals(listOf(note),memory().snapshotForBackup().active)
    }
    private fun interrupted(cut:Int)=runBlocking {
        val first=mutableListOf<Int>()
        assertTrue(runCatching { journal().applyStages(backup,stages(first,cut)) }.isFailure)
        assertEquals((0..cut).toList(),first)
        assertEquals(cut,journal().nextStage(backup));assertTrue(journal().pending())
        assertTrue(runCatching{journal().commit()}.isFailure)
        val second=mutableListOf<Int>()
        assertTrue(journal().applyStages(backup,stages(second)))
        assertEquals((cut..5).toList(),second);verify()
        assertEquals(6,journal().nextStage(backup));assertTrue(journal().pending())
        journal().commit();assertFalse(journal().pending())
    }
    @Test fun cutAfterFactMergeReplaysOnlyUncheckpointedStage()=interrupted(0)
    @Test fun cutAfterSummaryMergeKeepsFactAndNoDuplicateSummary()=interrupted(1)
    @Test fun cutAfterProjectMergeKeepsEarlierRecords()=interrupted(2)
    @Test fun cutAfterSourceMergeDoesNotDuplicateSourceIdentity()=interrupted(3)
    @Test fun cutAfterUsageMergeDoesNotDoubleCountTokens()=interrupted(4)
    @Test fun cutAfterExplicitMemoryMergeDoesNotResurrectOrDuplicateNote()=interrupted(5)
    @Test fun firstCheckpointFailurePreventsEveryStorePort()=runBlocking {
        val blocked=File(f("missing-directory"),"progress")
        val calls=mutableListOf<Int>()
        assertTrue(runCatching{MemoryRestoreJournal(blocked,6,true).applyStages(backup,stages(calls))}.isFailure)
        assertTrue(calls.isEmpty());assertFalse(f("facts.json").exists())
    }
    @Test fun wrongArchiveForInterruptedCompositeNeverInvokesAnyPort()=runBlocking {
        val first=mutableListOf<Int>();assertTrue(runCatching{journal().applyStages(backup,stages(first,3))}.isFailure)
        val later=mutableListOf<Int>()
        assertTrue(runCatching{journal().applyStages("other".toByteArray(),stages(later))}.isFailure)
        assertTrue(later.isEmpty());assertEquals(3,journal().nextStage(backup))
        journal().applyStages(backup,stages(later));verify()
    }
    @Test fun allStoresRemainPendingUntilVerificationCommit()=runBlocking {
        val calls=mutableListOf<Int>();assertFalse(journal().applyStages(backup,stages(calls)))
        verify();assertTrue(journal().pending());assertTrue(journal().baselinedRecord());assertEquals(6,
            journal().nextStage(backup))
        journal().commit();assertFalse(journal().pending())
    }
    @Test fun verificationRewindReplaysAllSixRealPortsWithoutDuplication()=runBlocking {
        val calls=mutableListOf<Int>();journal().applyStages(backup,stages(calls));verify()
        journal().rewind(backup);assertEquals(0,journal().nextStage(backup))
        val again=mutableListOf<Int>();journal().applyStages(backup,stages(again))
        assertEquals((0..5).toList(),again);verify();journal().commit()
    }
}
