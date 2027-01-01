package org.ecangi.agent.cleanv2.components

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.deepmemory.RecoveryCode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecoveryStateTest {
    @get:Rule val tmp = TemporaryFolder()
    private val phone by lazy { FakePhone(tmp.root) }
    private fun state(scope: CoroutineScope) = RecoveryState(phone, scope) { id, _ -> "$id" }

    @Before fun start() = phone.start()
    @After fun stop() = FakePhone.stop()

    @Test fun aNewCodeIsShownUntilItWasTypedBackAndNoSecretStaysInTheField() = runBlocking {
        lateinit var s: RecoveryState
        coroutineScope { s = state(this); s.newCode(Credential.CODE_ONE); assertTrue(s.busy) }
        val code = s.code
        assertNotNull(RecoveryCode.normalize(code.toCharArray()))
        coroutineScope { s = state(this).also { it.code = code; it.typed = "a wrong one" }; s.check() }
        assertEquals("${R.string.recovery_check_bad}", s.notice)
        assertEquals("the code stays until it was proven", code, s.code)
        assertEquals("", s.typed)
        coroutineScope { s = state(this).also { it.code = code; it.typed = code }; s.check() }
        assertEquals("${R.string.recovery_check_ok}", s.notice)
        assertEquals("", s.code)
        assertNotNull(s.view?.credentials?.get(Credential.CODE_ONE))
        assertFalse(s.busy)
    }

    /** The screen showed the code while its buttons still slept, so a quick tap on Check was lost without a word. */
    @Test fun theCodeIsShownOnlyWhenTheScreenTakesTheNextTap() = runBlocking {
        lateinit var s: RecoveryState
        val early = mutableListOf<String>()
        coroutineScope {
            // What the screen could draw: every moment between two steps of the main thread while the action runs.
            s = state(this)
            s.newCode(Credential.CODE_ONE)
            while (s.busy) { if (s.busy && s.code.isNotEmpty()) early += s.code; yield() }
        }
        assertEquals("a code beside sleeping buttons", emptyList<String>(), early.distinct())
        assertNotNull(RecoveryCode.normalize(s.code.toCharArray()))
    }

    @Test fun aFailureIsSaidAndASecondTapWhileBusyDoesNothing() = runBlocking {
        lateinit var s: RecoveryState
        coroutineScope {
            s = state(this)
            s.saveNow()
            s.run { "second" }
        }
        assertEquals("no copy outside Eagle, so not called done", "${R.string.recovery_failed}", s.notice)
        coroutineScope { s = state(this).also { it.typed = "x" }; s.prepare(null) }
        assertEquals("${R.string.recovery_failed}", s.notice)
        coroutineScope { s = state(this).also { it.typed = "x" }; s.restoreHere() }
        assertEquals("${R.string.recovery_failed}", s.notice)
    }
}
