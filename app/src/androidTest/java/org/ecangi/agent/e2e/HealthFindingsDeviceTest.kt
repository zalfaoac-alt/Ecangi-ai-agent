package org.ecangi.agent.e2e

import android.content.Context
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.ecangi.agent.cleanv2.components.HealthDialog
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.deepmemory.SqliteVault
import org.ecangi.agent.iaaa.diag.DatabaseCheck
import org.ecangi.agent.iaaa.diag.Diagnostics
import org.ecangi.agent.iaaa.diag.Fault
import org.ecangi.agent.iaaa.diag.HealthDetails
import org.ecangi.agent.iaaa.diag.Incident
import org.ecangi.agent.iaaa.diag.Service
import org.ecangi.agent.iaaa.diag.ServiceLog
import org.ecangi.agent.iaaa.diag.ServiceRules
import org.ecangi.agent.iaaa.diag.ServiceWatch
import org.ecangi.agent.iaaa.perf.PaceDay
import org.ecangi.agent.iaaa.perf.PaceLog
import org.ecangi.agent.iaaa.perf.PaceWatch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.time.LocalDate

/** DIA-01, 05, 06, 07, 08, 12, 13, 14, 15 on the phone: real workers, real databases, the real health screen. */
@RunWith(AndroidJUnit4::class)
class HealthFindingsDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val diag get() = File(app.filesDir, "diag")
    private val names = listOf("incidents.json", ServiceLog.NAME, PaceLog.NAME)

    @Before @After fun fresh() {
        diag.listFiles().orEmpty().filter { f -> names.any { f.name.startsWith(it) } }.forEach { it.delete() }
    }

    private fun incidents() = Diagnostics.store(app).all()

    class BrokenWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
        override suspend fun doWork(): Result = error("token=never-shown-1234")
    }

    /** WorkManager swallows this error; without Eagle's own configuration nobody would ever know. */
    @Test fun aFailedBackgroundWorkerIsWrittenDownWithItsPlace() {
        val work = OneTimeWorkRequestBuilder<BrokenWorker>().build()
        WorkManager.getInstance(app).enqueue(work).result.get()
        val end = SystemClock.elapsedRealtime() + 30_000
        while (WorkManager.getInstance(app).getWorkInfoById(work.id).get()?.state != WorkInfo.State.FAILED) {
            assertTrue("the worker did not end", SystemClock.elapsedRealtime() < end)
            SystemClock.sleep(100)
        }
        val found = incidents().single { it.rule == "worker-failed" }
        assertTrue("${found.evidence}", found.evidence.any { "BrokenWorker.doWork" in it })
        assertFalse("never-shown" in found.toString())
    }

    @Test fun theRealDatabasesAreReadThroughAndFoundWhole() {
        val results = DatabaseCheck.run(DatabaseCheck.sources(app))
        assertTrue("$results", results.any { it.database == "memory and chats" })
        assertTrue("$results", results.all { it.state == DatabaseCheck.State.OK })
    }

    /** Positive control: bytes inside a real database file are overwritten, as a failing phone storage would do. */
    @Test fun aDatabaseDamagedInsideIsFoundAndNotTouched() {
        val first = "damage-source.db"
        val name = "damage-test.db"
        val root = File(app.cacheDir, "damage-test").apply { mkdirs() }
        fun files(of: String) = app.getDatabasePath(of).parentFile!!.listFiles().orEmpty().filter { it.name.startsWith(of) }
        (files(first) + files(name)).forEach { it.delete() }
        try {
            SqliteVault.open(app, first, root).apply { repeat(60) { store("record-$it", ByteArray(9_000) { b -> b.toByte() }) } }
            // A copy that nobody holds open: what is broken in it cannot be read again from another connection's pages.
            files(first).forEach { it.copyTo(app.getDatabasePath(name + it.name.removePrefix(first)), overwrite = true) }
            app.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use {
                it.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { c -> c.moveToFirst() }
                it.rawQuery("SELECT count(*) FROM docs", null).use { c -> c.moveToFirst(); assertEquals(60, c.getInt(0)) }
            }
            val file = app.getDatabasePath(name)
            val size = file.length()
            assertTrue("the copy is whole before it is damaged: $size", size > 60 * 9_000)
            RandomAccessFile(file, "rw").use { raw ->
                for (page in 2 until raw.length() / PAGE step 3) { raw.seek(page * PAGE); raw.write(ByteArray(64) { 0x5A }) }
            }
            SqliteVault.consumeReplacedDamaged()
            val again = SqliteVault.open(app, name, root)
            val replaced = SqliteVault.consumeReplacedDamaged()   // found already while opening, and moved aside
            val result = DatabaseCheck.run(listOf(DatabaseCheck.Source("test") { again.integrity() })).single()
            val left = files(name).map { it.name + ":" + it.length() }
            assertTrue("$result, $left", replaced || result.state != DatabaseCheck.State.OK)
            if (!replaced) assertEquals(Incident.Severity.P1.takeIf { result.state == DatabaseCheck.State.DAMAGED } ?: Incident.Severity.P2,
                DatabaseCheck.incidents(listOf(result)).single().severity)
            assertTrue("the damaged file must still be there: $left", files(name).any { it.length() >= size })
        } finally {
            (files(first) + files(name)).forEach { it.delete() }
            root.deleteRecursively()
        }
    }

    /** From the refusal to its proven end and its return, through the same check the phone runs every day. */
    @Test fun aRefusedServiceIsShownWithAdviceEndsWhenItAnswersAndItsReturnIsARegression() {
        val mail = ServiceWatch.MAILBOX
        val log = ServiceWatch.log(app)
        val now = System.currentTimeMillis()
        repeat(2) { assertTrue(log.note(mail, Fault.KEY_REFUSED, now + it)) }
        Diagnostics.check(app, daily = true)
        assertTrue(incidents().single { it.rule == ServiceRules.RULE }.open)
        assertTrue(log.note(mail, null, now + 10))
        Diagnostics.check(app, daily = true)
        assertEquals(Incident.Status.VERIFIED_RESOLVED, incidents().single { it.rule == ServiceRules.RULE }.status)
        repeat(2) { log.note(mail, Fault.KEY_REFUSED, now + 20 + it) }
        Diagnostics.check(app, daily = true)
        val back = incidents().single { it.rule == ServiceRules.RULE }
        assertEquals(1, back.returns)
        compose.setContent { HealthDialog {} }
        val advice = tr("المفتاح أو تسجيل الدخول مرفوض. أدخله من جديد في الإعدادات.")
        compose.waitUntil(20_000) { compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().isNotEmpty() }
        listOf(advice, tr("عاد بعد إصلاحه")).forEach { words ->
            compose.waitUntil(20_000) { runCatching {
                compose.onNode(hasScrollAction()).performScrollToNode(hasText(words, substring = true)) }.isSuccess }
            assertTrue(words, compose.onAllNodesWithText(words, substring = true).fetchSemanticsNodes().isNotEmpty())
        }
    }

    /** A slow phone is found from what was really recorded, and the report carries the measurements. */
    @Test fun slowOpeningIsFoundFromTheRecordAndIsInTheReport() {
        assertTrue(PaceWatch.log(app).add(LocalDate.now(), PaceDay(cold = listOf(8_000, 9_000, 9_500))))
        Diagnostics.check(app, daily = true)
        assertTrue(incidents().any { it.rule == "slow-start" && it.component == "performance" })
        val lines = Diagnostics.resources(app)
        assertTrue(lines, "opening, last 7 days: half within 9000 ms" in lines)
        assertTrue(lines, "database of memory and chats: OK" in lines)
        assertTrue(lines, "used by Eagle, last 7 days (counted by Android)" in lines)
    }

    @Test fun theSharedPartNeverNamesHisServers() {
        ServiceWatch.log(app).note(Service(Service.Kind.MCP, "private-clinic.example"), Fault.SERVER, 1_000)
        val details = HealthDetails(emptyList(), null, ServiceWatch.log(app).all())
        assertFalse("private-clinic" in details.markdown() + details.json())
        assertTrue("MCP server #" in details.markdown())
    }

    private companion object { const val PAGE = 4_096L }
}
