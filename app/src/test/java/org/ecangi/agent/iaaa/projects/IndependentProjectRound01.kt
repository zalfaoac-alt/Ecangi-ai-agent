package org.ecangi.agent.iaaa.projects
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONArray
import java.io.File
import java.nio.file.Files
class IndependentProjectRound01 {
    private fun root()= Files.createTempDirectory("eagle-r01-synthetic").toFile()
    private fun backup(s:ProjectStore)=JSONArray().apply { s.all().forEach { put(ProjectStore.encode(it)) } }
    @Test fun restoredSameNameMustNotChooseOneOfTwoDistinctProjectsArbitrarily() {
        val dir=root(); val fa=File(dir,"a.json"); val fb=File(dir,"b.json")
        val a=ProjectStore(fa); val b=ProjectStore(fb)
        val pa=a.create("Atlas", "Fictional depot A", now=1)
        val pb=b.create("Atlas", "Fictional depot B", now=1)
        assertNotEquals(pa.id,pb.id)
        a.setState(pa.id,"A state",now=2); b.setState(pb.id,"B state",now=2)
        val ba=backup(a); val bb=backup(b)
        assertEquals(1,a.mergeFrom(bb)); assertEquals(1,b.mergeFrom(ba))
        val first=ProjectStore(fa); val second=ProjectStore(fb)
        assertEquals(2,first.all().size); assertEquals(2,second.all().size)
        val aFound=first.find("Atlas"); val bFound=second.find("Atlas")
        println("two_equal_names distinct_ids=2 A_lookup=${aFound?.state} B_lookup=${bFound?.state}")
        assertNull("Ambiguous exact name cannot choose an arbitrary project",aFound)
        assertNull("Ambiguous exact name cannot choose an arbitrary project",bFound)
    }
    @Test fun twoEqualTimeConflictingStatesMustConvergeOrReportConflict() {
        val dir=root(); val fa=File(dir,"a.json"); val fb=File(dir,"b.json")
        val a=ProjectStore(fa); val b=ProjectStore(fb)
        val p=a.create("Depot", "Synthetic objective", now=1)
        assertEquals(1,b.mergeFrom(backup(a)))
        a.setState(p.id,"Olive selected",now=10)
        b.setState(p.id,"Cedar selected",now=10)
        val ba=backup(a); val bb=backup(b)
        a.mergeFrom(bb); b.mergeFrom(ba)
        val aa=ProjectStore(fa).all().single(); val ab=ProjectStore(fb).all().single()
        println("equal_time merge A=${aa.state} B=${ab.state}; histories=${aa.history.map{it.second}} / ${ab.history.map{it.second}}")
        assertEquals("The merge is specified to be order-independent",aa.state,ab.state)
    }
    @Test fun projectStateAndDueMustRespectTheSameSecretBoundaryAsNoteText() {
        val f=File(root(),"p.json"); val s=ProjectStore(f)
        val p=s.create("Depot","Synthetic objective",now=1)
        val fake="password: SYNTHETIC-NOT-A-REAL-SECRET"
        assertNull(s.addEntry(p.id,"note",fake,now=2))
        s.setState(p.id,fake,now=3)
        val entry=s.addEntry(p.id,"deadline","Synthetic deadline",due=fake,now=4)
        val actual=ProjectStore(f).all().single()
        val brief=ProjectStore.brief(actual)
        println("secret_boundary note_refused=true state_retained=${actual.state.contains(fake)} due_retained=${entry?.due==fake} brief_contains=${brief.contains(fake)}")
        assertFalse("State must reject/redact identical synthetic secret",actual.state.contains(fake))
        assertFalse("Due must reject/redact identical synthetic secret",actual.entries.any{it.due.contains(fake)})
        assertFalse("Automatic project brief must not expose it",brief.contains(fake))
    }
    @Test fun distinctUniqueNamesAndLaterDecisionRemainUsableAfterReopen() {
        val dir=root(); val a=ProjectStore(File(dir,"a.json")); val b=ProjectStore(File(dir,"b.json"))
        val p=a.create("Atlas A","fiction",now=1)
        a.setState(p.id,"Old",now=2)
        b.mergeFrom(backup(a)); b.setState(p.id,"New",now=3)
        a.mergeFrom(backup(b)); assertEquals("New",ProjectStore(File(dir,"a.json")).find("Atlas A")?.state)
        a.create("Atlas B","fiction",now=4)
        assertNull(a.find("Atlas"))
    }

    @Test fun conflictingWordsRemainExplicitUntilOwnerResolvesAndReplayIsIdempotent() {
        val dir=root(); val a=ProjectStore(File(dir,"a.json")); val b=ProjectStore(File(dir,"b.json"))
        val p=a.create("Depot","Synthetic objective",now=1)
        b.mergeFrom(backup(a))
        a.setState(p.id,"Synthetic Olive",now=10); b.setState(p.id,"Synthetic Cedar",now=10)
        val ba=backup(a); val bb=backup(b)
        a.mergeFrom(bb); b.mergeFrom(ba)
        val merged=a.find("project:${p.id}")!!
        assertEquals(merged,b.all().single())
        assertEquals(listOf("Synthetic Cedar","Synthetic Olive"),ProjectStore.stateAlternatives(merged))
        assertTrue(ProjectStore.brief(merged).contains("Unresolved state"))
        assertFalse(ProjectStore.brief(merged).contains("Latest confirmed state"))
        assertEquals(0,a.mergeFrom(ba))
        a.setState(p.id,"Owner resolved",now=11); b.mergeFrom(backup(a))
        assertEquals("Owner resolved",b.all().single().state)
        assertTrue(b.all().single().history.map{it.second}.containsAll(listOf("Synthetic Cedar","Synthetic Olive")))
    }
    @Test fun importAndProjectionMaskLegacySecretAndInvalidDueIsNotCreated(){
        val s=ProjectStore(File(root(),"p.json"))
        val p=s.create("Depot","Synthetic objective",now=1)
        val secret="password: SYNTHETIC-NOT-A-REAL-SECRET"
        val incoming=p.copy(state=secret,stateAt=2,updated=2,entries=listOf(
            ProjectStore.Entry("q","deadline","synthetic",2,secret)))
        s.mergeFrom(JSONArray().put(ProjectStore.encode(incoming)))
        assertFalse(ProjectStore.brief(s.all().single()).contains(secret))
        assertFalse(ProjectStore.encode(s.all().single()).toString().contains(secret))
        assertNull(s.addEntry(p.id,"deadline","no date",due="not an ISO date"))
        assertNotNull(s.addEntry(p.id,"deadline","valid date",due="2027-01-02"))
    }
}
