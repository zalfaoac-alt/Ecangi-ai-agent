package org.ecangi.agent.iaaa.learning

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.components.RecoveryActions
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.deepmemory.BackupLedger
import org.ecangi.agent.iaaa.deepmemory.BackupProblem
import org.ecangi.agent.iaaa.deepmemory.BackupSnapshot
import org.ecangi.agent.iaaa.deepmemory.BackupTarget
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.deepmemory.InMemoryVault
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.VaultInstaller
import org.ecangi.agent.iaaa.deepmemory.rememberWords
import org.ecangi.agent.iaaa.deepmemory.VaultRouting
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** GPT re-audit of 2026-12-23, AL-01-R1 to R3: through the app's own observer, stores, backup, restore and Stop. */
class LearningClosureTest {
    @get:Rule val tmp = TemporaryFolder()
    private val phone by lazy { FakePhone(tmp.newFolder("old")) }
    private val now = LocalDateTime.of(2026, 12, 23, 22, 0)
    private val refusal = AgentAnswer("", listOf(ToolExecutionRecord("1", "dial", false, "DENIED_BY_OWNER")), 1)
    private val shared = ModuleRegistry::class.java.getDeclaredField("shared").apply { isAccessible = true }
    private val before = shared.get(null)
    private lateinit var registry: ModuleRegistry
    private lateinit var listener: (Boolean) -> Unit

    /** The memory of [of] as at a start of the app: its key, and its own vault for the records that belong there. */
    private val vaults = HashMap<FakePhone, InMemoryVault>()
    private fun open(of: FakePhone) {
        of.start()
        close()
        val vault = vaults.getOrPut(of) { InMemoryVault(of.filesDir) }
        VaultInstaller.installWith(of.filesDir) { VaultInstaller.Opened(vault, false) }
    }

    private fun close() {
        SecureJson.vault = null
        SecureJson.unavailableRoot = null
        SecureJson.vaultAuthority = false
        SecureJson.unresolved = emptySet()
        SecureJson.restoreHeld = false
        SecureJson.restoring = false
        SecureJson.restoreWriter.remove()
        DeepMemory.reopen()
    }

    @Before fun start() {
        open(phone)
        ScreenPolicy.resume(byOwner = true)
        registry = ModuleRegistry(File(tmp.root, "modules.json"), ModuleAuditLog(File(tmp.root, "audit.jsonl")))
        registry.register(LearningModule())
        registry.setEnabled(LearningModule.ID, true)
        listener = registry.followOwnerStop()
        shared.set(null, registry)
    }

    @After fun end() {
        ScreenPolicy.removeStopListener(listener)
        ScreenPolicy.resume(byOwner = true)
        shared.set(null, before)
        close()
        FakePhone.stop()
    }

    private fun file(name: String, of: FakePhone = phone) = File(of.filesDir, name)
    private fun observe() = runBlocking(PhoneIntents.Owner("call Sami")) {
        ExperienceObserver.observed(phone, refusal, now)
    }
    private fun counted(of: FakePhone = phone) =
        ExperienceObserver.store(of).load().days.values.sumOf { it.tools["dial"]?.declined ?: 0 }
    private fun waiting() = ExperienceInbox(file(ExperienceInbox.FILE_NAME)).load()

    // ---- R1: his Stop has returned, then storage that hung goes on ----

    /** The key is used after the last look at the permission: [LAST_USE] seals the bytes that are about to be saved. */
    private fun nothingLandsAfter(name: String, revoke: () -> Unit) {
        observe()
        val real = checkNotNull(DeviceKey.override)
        val uses = AtomicInteger()
        val hung = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        DeviceKey.override = {
            if (uses.incrementAndGet() == LAST_USE) { hung.countDown(); goOn.await(HANG, TimeUnit.SECONDS) }
            real()
        }
        val writer = thread { observe() }
        assertTrue(hung.await(HANG, TimeUnit.SECONDS))
        revoke()
        val atReturn = file(name).readBytes()
        goOn.countDown()
        writer.join()
        DeviceKey.override = real
        assertArrayEquals("saved after he was told it stopped", atReturn, file(name).readBytes())
    }

    @Test fun afterStopReturnedAHungSaveNeverReachesTheCounts() =
        nothingLandsAfter(ExperienceStore.FILE_NAME) { ScreenPolicy.stopAll(byOwner = true) }

    @Test fun afterTheSwitchReturnedAHungSaveNeverReachesTheCounts() =
        nothingLandsAfter(ExperienceStore.FILE_NAME) { registry.setEnabled(LearningModule.ID, false) }

    @Test fun afterStopReturnedAHungSaveNeverReachesTheInbox() {
        file("memory-restore-progress").writeText("unfinished")
        nothingLandsAfter(ExperienceInbox.FILE_NAME) { ScreenPolicy.stopAll(byOwner = true) }
    }

    @Test fun afterTheSwitchReturnedAHungSaveNeverReachesTheInbox() {
        file("memory-restore-progress").writeText("unfinished")
        nothingLandsAfter(ExperienceInbox.FILE_NAME) { registry.setEnabled(LearningModule.ID, false) }
    }

    // ---- R2: a backup that calls itself good carries what waits ----

    private fun ledger() = BackupLedger(phone)
    private suspend fun lostPhone(secret: String): FakePhone {
        val copy = checkNotNull(ledger().phone.newest()).readBytes()
        val next = FakePhone(tmp.newFolder("new"))
        open(next)
        assertTrue(MemoryBackup.restoreBytes(next, copy, secret.toCharArray()).contains("verified"))
        return next
    }

    @Test fun whatWaitsBecauseTheCountsCannotBeSavedIsRestoredOnANewPhone() = runBlocking {
        observe()
        val code = RecoveryActions.newCode(phone, Credential.CODE_ONE)
        val blocked = file("${ExperienceStore.FILE_NAME}.tmp").apply { assertTrue(mkdirs()) }
        observe()
        assertEquals("the counts are readable and could not be saved", 1, counted())
        assertEquals(1, waiting().size)
        val good = checkNotNull(ledger().phone.newest()).readBytes()
        MemoryBackup.autoBackup(phone, everywhere = true)
        val refused = ledger().problem != null || ledger().status(BackupTarget.PHONE).failingSince != 0L
        if (refused) assertArrayEquals(good, checkNotNull(ledger().phone.newest()).readBytes())
        else assertEquals("a copy reported as good lost what he had authorized", 2, counted(lostPhone(code)))
        assertTrue(blocked.exists())
    }

    /** The copy is made without writing to the counts, and what it already carries is not counted again anywhere. */
    @Test fun whatWaitsIsCountedOnceOnBothPhonesHoweverOftenTheCopyIsRestored() = runBlocking {
        file("memory-restore-progress").writeText("unfinished")
        repeat(2) { observe() }
        assertTrue(file("memory-restore-progress").delete())
        val code = RecoveryActions.newCode(phone, Credential.CODE_ONE)
        assertEquals("a copy changes nothing here", 0 to 2, counted() to waiting().size)
        val copy = checkNotNull(ledger().phone.newest()).readBytes()
        MemoryBackup.restoreBytes(phone, copy, code.toCharArray())
        assertEquals(2, counted())
        observe()
        assertEquals("the two that waited were already in the restored counts", 3, counted())
        assertTrue(waiting().isEmpty())
        val next = FakePhone(tmp.newFolder("new"))
        open(next)
        repeat(2) { MemoryBackup.restoreBytes(next, copy, code.toCharArray()) }
        assertEquals(2, counted(next))
    }

    @Test fun whatIsInNoStorageStopsTheCopyAndTheGoodOneStays() = runBlocking {
        observe()
        val code = RecoveryActions.newCode(phone, Credential.CODE_ONE)
        val good = checkNotNull(ledger().phone.newest()).readBytes()
        listOf(ExperienceStore.FILE_NAME, ExperienceInbox.FILE_NAME).forEach { assertTrue(file("$it.tmp").mkdirs()) }
        observe()
        assertFalse(MemoryBackup.autoBackup(phone, everywhere = true))
        assertEquals(BackupProblem.MEMORY_UNREADABLE, ledger().problem)
        assertArrayEquals(good, checkNotNull(ledger().phone.newest()).readBytes())
        listOf(ExperienceStore.FILE_NAME, ExperienceInbox.FILE_NAME).forEach { assertTrue(file("$it.tmp").delete()) }
        MemoryBackup.autoBackup(phone, everywhere = true)
        assertNull(ledger().problem)
        assertEquals("kept in this process, stored now and carried", 2, counted(lostPhone(code)))
    }

    /** The first look at memory a copy takes, after it made sure that nothing was waiting. */
    private fun whileACopyIsPrepared(arrival: () -> Unit) {
        val real = checkNotNull(DeviceKey.override)
        val once = AtomicInteger()
        DeviceKey.override = {
            val preparing = Throwable().stackTrace.any {
                it.className == BackupSnapshot::class.java.name && it.methodName == "snapshot"
            }
            if (preparing && once.getAndIncrement() == 0) thread { arrival() }.join(TimeUnit.SECONDS.toMillis(HANG))
            real()
        }
        try {
            DeepMemory.reopen()   // so the copy really reads
            runBlocking { MemoryBackup.autoBackup(phone, everywhere = true) }
        } finally { DeviceKey.override = real }
        assertTrue("it arrived during the preparation", once.get() > 0)
    }
    private fun blockStorage(on: Boolean) = listOf(ExperienceStore.FILE_NAME, ExperienceInbox.FILE_NAME)
        .forEach { file("$it.tmp").run { assertTrue(if (on) mkdirs() else delete()) } }

    /** Supervisory audit of 2026-12-24, R2: the start of a copy is not its end. */
    @Test fun oneThatArrivesWhileACopyIsPreparedAndReachesNoStorageIsNeverReportedAsSaved() = runBlocking {
        DeepMemory.rememberWords(phone, "My name is Fixture")
        observe()
        val code = RecoveryActions.newCode(phone, Credential.CODE_ONE)
        assertNull(ledger().problem)
        val okAt = ledger().status(BackupTarget.PHONE).okAt
        Thread.sleep(5)
        whileACopyIsPrepared { blockStorage(true); observe() }
        assertEquals("only this process holds it", 1 to 0, counted() to waiting().size)
        assertEquals("not called complete", BackupProblem.NOT_COMPLETE, ledger().problem)
        assertEquals("no new success is recorded", okAt, ledger().status(BackupTarget.PHONE).okAt)
        blockStorage(false)
        MemoryBackup.autoBackup(phone, everywhere = true)
        assertNull(ledger().problem)
        assertEquals("stored now and carried", 2, counted(lostPhone(code)))
    }

    /** One that arrives and is stored belongs to the next copy; this one is good as of its own moment. */
    @Test fun oneThatArrivesWhileACopyIsPreparedAndIsStoredIsInTheNextCopy() = runBlocking {
        DeepMemory.rememberWords(phone, "My name is Fixture")
        val code = RecoveryActions.newCode(phone, Credential.CODE_ONE)
        whileACopyIsPrepared { observe() }
        assertNull(ledger().problem)
        assertEquals(1, counted())
        MemoryBackup.autoBackup(phone, everywhere = true)
        assertEquals(1, counted(lostPhone(code)))
    }

    // ---- R3: once means once, and every one of them ----

    private fun learnedOn(of: FakePhone, vararg ids: String) =
        ExperienceObserver.store(of).apply { absorb(ids.map(::seen)) }

    /** Supervisory audit of 2026-12-24, R3: counted on two phones, so both counts and both names must survive. */
    @Test fun whatTwoPhonesLearnedOnTheSameDayIsAllKeptInAnyOrderAndHoweverOften() {
        val one = learnedOn(phone, "a1", "a2", "a3")
        val two = learnedOn(FakePhone(tmp.newFolder("second")), "b1", "b2")
        val before = one.load()
        repeat(3) { two.mergeFrom(before) }
        repeat(3) { one.mergeFrom(two.load()); two.mergeFrom(one.load()) }
        fun total(s: ExperienceStore) = s.load().days.getValue(now.toLocalDate())
        for (s in listOf(one, two)) {
            assertEquals(5, total(s).tools.getValue("dial").declined)
            assertEquals(5, total(s).parts.getValue(DayPart.NIGHT))
            s.absorb(listOf("a1", "a2", "a3", "b1", "b2").map(::seen))
            assertEquals("none of them counts again", 5, total(s).tools.getValue("dial").declined)
        }
        assertEquals(one.load(), two.load())
    }

    @Test fun aRestoreOverAPhoneThatAlreadyLearnedKeepsBothAndRepeatingItChangesNothing() = runBlocking {
        observe(); observe()
        val code = RecoveryActions.newCode(phone, Credential.CODE_ONE)
        val copy = checkNotNull(ledger().phone.newest()).readBytes()
        val next = FakePhone(tmp.newFolder("used"))
        open(next)
        learnedOn(next, "b1", "b2", "b3")
        repeat(2) {
            assertTrue(MemoryBackup.restoreBytes(next, copy, code.toCharArray()).contains("verified"))
            assertEquals(5, counted(next))
        }
        // The phone the copy came from goes on counting; its next copy brings only what is new.
        open(phone)
        observe()
        MemoryBackup.autoBackup(phone, everywhere = true)
        val later = checkNotNull(ledger().phone.newest()).readBytes()
        open(next)
        MemoryBackup.restoreBytes(next, later, code.toCharArray())
        assertEquals(6, counted(next))
    }
    /** Neither version of [name] opens. Until he decides, no copy without it is good or replaces the good one. */
    private suspend fun lossStopsTheCopy(name: String): String {
        ScheduleStore(file("schedules.json")).add(true, "08:00", "water")
        if (name == ExperienceInbox.FILE_NAME) file("memory-restore-progress").writeText("unfinished")
        repeat(2) { observe() }
        file("memory-restore-progress").delete()
        val code = RecoveryActions.newCode(phone, Credential.CODE_ONE)
        assertNull(ledger().problem)
        val good = checkNotNull(ledger().phone.newest()).readBytes()
        val okAt = ledger().status(BackupTarget.PHONE).okAt
        val broken = listOf(name, "$name.prev").map(::file).filter { it.exists() }
        broken.forEach { it.writeBytes(byteArrayOf(1, 2, 3)) }
        observe()   // Eagle goes on learning and looking at its reminders meanwhile
        ScheduleStore(file("schedules.json")).all()
        repeat(3) { assertFalse(MemoryBackup.autoBackup(phone, everywhere = true)) }
        assertEquals(BackupProblem.MEMORY_UNREADABLE, ledger().problem)
        assertEquals("no new success", okAt, ledger().status(BackupTarget.PHONE).okAt)
        assertArrayEquals(good, checkNotNull(ledger().phone.newest()).readBytes())
        assertEquals("shown to him on the memory screen", listOf(name), SecureJson.recordsAwaitingOwner())
        assertEquals("what was broken is kept", broken.size,
            phone.filesDir.list().orEmpty().count { it.startsWith("$name.") && it.endsWith(VaultRouting.LOST) })
        return code
    }

    /** His restore brings back what was lost, and copies go on. */
    private fun lossEndsWithHisRestore(name: String) = runBlocking {
        val code = lossStopsTheCopy(name)
        val copy = checkNotNull(ledger().phone.newest()).readBytes()
        assertTrue(MemoryBackup.restoreBytes(phone, copy, code.toCharArray()).contains("verified"))
        assertTrue("both of those in the copy are back", counted() >= 2)
        assertEquals(1, ScheduleStore(file("schedules.json")).transferSnapshot().size)
        MemoryBackup.autoBackup(phone, everywhere = true)
        assertNull(ledger().problem)
        assertEquals(emptyList<String>(), SecureJson.recordsAwaitingOwner())
        assertEquals(counted(), counted(lostPhone(code)))
    }

    @Test fun lostCountsStopTheCopyUntilHeRestores() = lossEndsWithHisRestore(ExperienceStore.FILE_NAME)
    @Test fun aLostInboxStopsTheCopyUntilHeRestores() = lossEndsWithHisRestore(ExperienceInbox.FILE_NAME)
    @Test fun lostRemindersStopTheCopyUntilHeRestores() = lossEndsWithHisRestore("schedules.json")

    @Test fun copiesGoOnWhenHeStartsTheLostPartAfresh() = runBlocking {
        lossStopsTheCopy(ExperienceStore.FILE_NAME)
        VaultInstaller.acceptFreshStart()
        MemoryBackup.autoBackup(phone, everywhere = true)
        assertNull(ledger().problem)
        assertEquals(emptyList<String>(), SecureJson.recordsAwaitingOwner())
    }

    /** The previous version still opens: nothing is lost, so nothing is asked of him and copies go on. */
    @Test fun aBrokenVersionWithAGoodOneBesideItStopsNothing() = runBlocking {
        repeat(3) { observe() }
        val code = RecoveryActions.newCode(phone, Credential.CODE_ONE)
        file(ExperienceStore.FILE_NAME).writeBytes(byteArrayOf(1, 2, 3))
        MemoryBackup.autoBackup(phone, everywhere = true)
        observe()
        MemoryBackup.autoBackup(phone, everywhere = true)
        assertNull(ledger().problem)
        assertEquals(counted(), counted(lostPhone(code)))
    }

    // ---- R3: once means once ----

    private fun seen(id: String) =
        Observation(now.toLocalDate(), DayPart.NIGHT, mapOf("dial" to Outcome.DECLINED), id)

    @Test fun theFirstObservationOfferedAgainAfterMoreThanAThousandIsNotCountedAgain() {
        val store = ExperienceObserver.store(phone)
        store.absorb(listOf(seen("the-first")))
        repeat(MANY) { store.absorb(listOf(seen("later-$it"))) }
        store.absorb(listOf(seen("the-first")))
        assertEquals(MANY + 1, counted())
    }

    @Test fun anObservationCountedBeforeABackupIsNotCountedAgainAfterItsRestore() = runBlocking {
        val store = ExperienceObserver.store(phone)
        store.absorb(listOf(seen("a"), seen("b")))
        val code = RecoveryActions.newCode(phone, Credential.CODE_ONE)
        val next = lostPhone(code)
        assertEquals(2, counted(next))
        ExperienceObserver.store(next).absorb(listOf(seen("a"), seen("c")))
        assertEquals(3, counted(next))
    }

    /** A previous decision cannot authorize damage occurring later in real time after a wall-clock rollback. */
    @Test fun earlierDecisionCannotHideNewLossAfterClockRollback() = runBlocking {
        val reminders = ScheduleStore(file("schedules.json"))
        reminders.add(true, "08:00", "water")
        repeat(2) { observe() }
        RecoveryActions.newCode(phone, Credential.CODE_ONE)
        val good = checkNotNull(ledger().phone.newest()).readBytes()
        val successAt = ledger().status(BackupTarget.PHONE).okAt

        // Model the earlier owner decision while the wall clock was two days ahead of its present value.
        VaultInstaller.acceptFreshStart(System.currentTimeMillis() + TimeUnit.DAYS.toMillis(2))
        val name = ExperienceStore.FILE_NAME
        listOf(file(name), file("$name.prev")).filter { it.exists() }
            .forEach { it.writeBytes(byteArrayOf(1, 2, 3)) }
        observe() // detects and sets aside the newly damaged bytes at the present, lower wall clock
        assertTrue("new loss marker exists", name in VaultRouting.lostFiles(phone.filesDir, 0))

        val accepted = MemoryBackup.autoBackup(phone, everywhere = true)
        val unchanged = good.contentEquals(checkNotNull(ledger().phone.newest()).readBytes())
        assertTrue("new damaged section reported good=$accepted, prior good bytes unchanged=$unchanged",
            !accepted && unchanged && ledger().status(BackupTarget.PHONE).okAt == successAt)
    }

    private companion object {
        const val HANG = 30L
        const val MANY = 1_050
        /** Reading the file, checking the version it replaces, sealing the new one. */
        const val LAST_USE = 3
    }
}
