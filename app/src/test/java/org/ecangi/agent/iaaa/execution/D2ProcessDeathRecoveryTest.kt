package org.ecangi.agent.iaaa.execution

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.FileWriteProof
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import javax.crypto.spec.SecretKeySpec

private const val CRASH_EXIT = 73
private const val START = 1_000L
private fun fixtureKey() = SecretKeySpec(ByteArray(32) { 61 }, "AES")

/** Only ever run in the test's child JVM. It stops inside the synthetic executor before returning a receipt. */
object D2CrashFixtureProcess {
    @JvmStatic fun main(args: Array<String>) {
        DeviceKey.override = ::fixtureKey
        runBlocking<Unit> {
            val fixture = File(args[0])
            val store = ExecutionStore(File(fixture, "tasks.json")) { START }
            TaskRunner.advance(store, args[1], "crash-fixture", TaskRunner.Env(true, false, START)) { name, _ ->
                check(name == "save_to_file")
                FileOutputStream(File(fixture, "effect.log"), true).use {
                    it.write("write happened\n".toByteArray(Charsets.UTF_8))
                    it.fd.sync()
                }
                Runtime.getRuntime().halt(CRASH_EXIT)
                error("child JVM returned after halt")
            }
            error("child JVM did not reach fixture executor")
        }
    }
}

class D2ProcessDeathRecoveryTest {
    @get:Rule val folder = TemporaryFolder()
    @Before fun installFixtureKey() { DeviceKey.override = ::fixtureKey }
    @After fun clearFixtureKey() { DeviceKey.override = null }

    private val file get() = File(folder.root, "tasks.json")
    private val attended = TaskRunner.Env(true, false, START)
    private suspend fun createApproved(store: ExecutionStore): String {
        val task = store.create("write evidence", "write evidence", listOf(ExecutionStore.Step(
            "write", "write", "save_to_file", """{"filename":"a.txt","content":"payload"}""", "match actual contents"
        )))
        requireNotNull(store.apply(task.id, TaskMachine.Event.QUEUE))
        assertEquals(TaskRunner.Outcome.WAITING_APPROVAL,
            TaskRunner.advance(store, task.id, "approve", attended) { _, _ -> error("reached executor before approval") })
        assertTrue(TaskRunner.approve(store, task.id, START))
        return task.id
    }

    @Test fun realChildDeathAfterEffectAndBeforeReceiptDoesNotReplay() = runBlocking<Unit> {
        val id = createApproved(ExecutionStore(file) { START })
        val cp = listOf(
            D2CrashFixtureProcess::class.java, TaskRunner::class.java, JSONObject::class.java,
            kotlin.Unit::class.java, kotlinx.coroutines.Job::class.java, android.content.Context::class.java
        ).mapNotNull { it.protectionDomain?.codeSource?.location?.toURI()?.let(::File)?.path }
            .plus(System.getProperty("java.class.path").orEmpty().split(File.pathSeparator)).distinct().joinToString(File.pathSeparator)
        val childLog = File(folder.root, "child.log")
        val child = ProcessBuilder(File(System.getProperty("java.home"), "bin/java").absolutePath,
            "-cp", cp, D2CrashFixtureProcess::class.java.name, folder.root.absolutePath, id)
            .redirectErrorStream(true).redirectOutput(childLog).start()
        try {
            assertTrue("child timed out; no crash proven", child.waitFor(20, TimeUnit.SECONDS))
            assertEquals(childLog.readText(), CRASH_EXIT, child.exitValue())
        } finally {
            if (child.isAlive) child.destroyForcibly()
        }
        val effect = File(folder.root, "effect.log")
        assertEquals(listOf("write happened"), effect.readLines())
        val restartedAt = START + TaskRunner.STALE_LEASE + 1
        val reopened = ExecutionStore(file) { restartedAt }
        val stranded = requireNotNull(reopened.get(id))
        assertEquals(TaskMachine.State.RUNNING, stranded.state)
        assertTrue(stranded.steps.single().output.isBlank())
        assertEquals(1, TaskRunner.recover(reopened, restartedAt))
        val held = requireNotNull(ExecutionStore(file) { restartedAt }.get(id))
        assertEquals(TaskMachine.State.OUTCOME_UNKNOWN, held.state)
        val never: StepExecutor = { _, _ -> throw AssertionError("unknown effect dispatched again") }
        val env = attended.copy(now = restartedAt)
        assertEquals(TaskRunner.Outcome.NOTHING, TaskRunner.advance(reopened, id, "restarted", env, never))
        assertTrue(TaskRunner.resolveUnknown(reopened, held, happened = true))
        assertEquals(TaskRunner.Outcome.COMPLETED, TaskRunner.advance(reopened, id, "reconciled", env, never))
        val reconciled = requireNotNull(reopened.get(id))
        assertTrue(reconciled.steps.single().ownerConfirmed)
        assertFalse(StepVerifier.allVerified(reconciled))
        assertEquals(listOf("write happened"), effect.readLines())
    }

    @Test fun concurrentRunnerAndLateReceiptCannotOverrideAnUncertainEffect() = runBlocking<Unit> {
        var simulatedNow = START
        val store = ExecutionStore(file) { simulatedNow }
        val id = createApproved(store)
        val started = CompletableDeferred<Unit>()
        val allowLateReceipt = CompletableDeferred<Unit>()
        val first = async {
            TaskRunner.advance(store, id, "first", attended) { _, _ ->
                started.complete(Unit)
                allowLateReceipt.await()
                true to JSONObject().put("saved", true).put("filename", "a.txt")
                    .put("bytes", 7).put("readBack", true)
                    .put("content_sha256", FileWriteProof.digest("payload".toByteArray())).toString()
            }
        }
        kotlinx.coroutines.withTimeout(5_000) { started.await() }
        val never: StepExecutor = { _, _ -> throw AssertionError("second runner dispatched") }
        try {
            assertEquals(TaskRunner.Outcome.NOTHING, TaskRunner.advance(store, id, "second", attended, never))
            simulatedNow += TaskRunner.STALE_LEASE + 1
            assertEquals(1, TaskRunner.recover(store, simulatedNow))
        } finally {
            allowLateReceipt.complete(Unit)
        }
        assertEquals(TaskRunner.Outcome.NOTHING, first.await())
        val reopened = ExecutionStore(file) { simulatedNow }
        val held = requireNotNull(reopened.get(id))
        assertEquals(TaskMachine.State.OUTCOME_UNKNOWN, held.state)
        assertTrue(held.steps.single().output.isBlank())
        assertEquals(TaskRunner.Outcome.NOTHING,
            TaskRunner.advance(reopened, id, "after restart", attended.copy(now = simulatedNow), never))
    }
}

