package org.ecangi.agent.iaaa.execution

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

class D2ArithmeticReceiptTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = 1000L
    private val input = """{"operation":"multiply","a":17,"b":21}"""

    @Before fun installFixtureKey() {
        DeviceKey.override = { SecretKeySpec(ByteArray(32) { 42 }, "AES") }
    }

    @After fun resetFixtureKey() { DeviceKey.override = null }

    private fun create(store: ExecutionStore): String {
        val t = store.create("Multiply 17 by 21", "Multiply 17 by 21", listOf(
            ExecutionStore.Step("arithmetic-1", "Multiply", "arithmetic", input, "357")
        ))
        requireNotNull(store.apply(t.id, TaskMachine.Event.QUEUE))
        return t.id
    }

    @Test fun aFiniteButWrongReceiptIsNeverVerifiedAfterReopeningTheStore() = runBlocking<Unit> {
        val file = File(folder.root, "wrong.json")
        val store = ExecutionStore(file) { now }
        val task = create(store)
        var dispatches = 0
        val result = TaskRunner.advance(store, task, "D2-regression", TaskRunner.Env(true, false, now)) { tool, args ->
            assertEquals("arithmetic", tool)
            assertEquals(17, args.getInt("a"))
            assertEquals(21, args.getInt("b"))
            dispatches++
            true to JSONObject().put("result", 356).toString()
        }
        val persisted = checkNotNull(ExecutionStore(file) { now }.get(task))
        assertEquals(1, dispatches)
        assertFalse("outcome=$result; state=${persisted.state}; step=${persisted.steps.single().state}; report=${persisted.report}",
            StepVerifier.allVerified(persisted))
        assertNotEquals(true, persisted.steps.single().verified)
        assertNotEquals(TaskRunner.Outcome.COMPLETED, result)
        assertNotEquals(TaskMachine.State.COMPLETED, persisted.state)
    }

    @Test fun aCorrectResultFromTheRealToolRemainsVerified() = runBlocking<Unit> {
        val file = File(folder.root, "correct.json")
        val store = ExecutionStore(file) { now }
        val task = create(store)
        var receipt = ""
        val result = TaskRunner.advance(store, task, "D2-control", TaskRunner.Env(true, false, now)) { tool, args ->
            assertEquals("arithmetic", tool)
            receipt = ArithmeticNativeTool().execute(args)
            true to receipt
        }
        assertEquals(357.0, JSONObject(receipt).getDouble("result"), 0.0)
        assertEquals(TaskRunner.Outcome.COMPLETED, result)
        assertTrue(StepVerifier.allVerified(checkNotNull(ExecutionStore(file) { now }.get(task))))
    }

    @Test fun verificationRequiresOperandsAndAFiniteNumericalReceipt() {
        val args = JSONObject(input)
        fun verdict(payload: String, request: JSONObject? = args) =
            StepVerifier.verify("arithmetic", true, payload, request).status
        assertEquals(StepVerifier.Status.VERIFIED, verdict("""{"result":357}"""))
        assertEquals(StepVerifier.Status.EXECUTED, verdict("""{"result":357}""", null))
        assertEquals(StepVerifier.Status.FAILED, verdict("""{"result":"357"}"""))
        assertEquals(StepVerifier.Status.FAILED, verdict("""{"result":"NaN"}""", null))
        assertEquals(StepVerifier.Status.FAILED, verdict("""{"ok":false,"result":357}"""))
        assertEquals(StepVerifier.Status.FAILED, verdict("""{"result":357}""",
            JSONObject("""{"operation":"divide","a":1,"b":0}""")))
        assertEquals(StepVerifier.Status.VERIFIED, verdict("""{"result":0.25}""",
            JSONObject("""{"operation":"divide","a":1,"b":4}""")))
    }
}
