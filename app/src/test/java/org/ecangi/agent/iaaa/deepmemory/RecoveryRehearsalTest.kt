package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecoveryRehearsalTest {
    @get:Rule val tmp = TemporaryFolder()
    private val phone = KeyWrap.newKey()
    private val ring = RecoveryKeyring(object : RecoveryKeyring.Saved {
        private var text: String? = null
        override fun read() = text
        override fun write(text: String) = true.also { this.text = text }
        override fun earlier() = null
    }) { phone }
    private val place by lazy { PhonePlace(tmp.root) }
    private val json = JSONObject().put("format", "eagle-memory").put("version", 1).put("exported", 1)
        .put("facts", JSONArray()).put("summaries", JSONObject()).put("sessions", JSONArray()).toString()
    private fun backup() = checkNotNull(ring.state()).let {
        place.write("a.eagle", BackupEnvelope.seal(it.key, it.header, json.toByteArray())) }
    private fun verified() = ring.state()?.verifiedAt.orEmpty()

    @Test fun onlyASecretThatReallyOpensTheCurrentCopyIsMarkedChecked() {
        val code = RecoveryCode.create()
        ring.set(Credential.PASSPHRASE, "the passphrase".toCharArray())
        ring.set(Credential.CODE_ONE, code.toCharArray())
        assertTrue(runCatching { RecoveryRehearsal.run(ring, place, code.toCharArray(), 5) }.isFailure)   // no copy yet
        backup()
        assertTrue(runCatching { RecoveryRehearsal.run(ring, place, "a wrong one".toCharArray(), 5) }.isFailure)
        assertTrue(verified().isEmpty())
        assertEquals(Credential.CODE_ONE, RecoveryRehearsal.run(ring, place, code.lowercase().toCharArray(), 5))
        assertEquals(mapOf(Credential.CODE_ONE to 5L), verified())
        ring.set(Credential.CODE_ONE, RecoveryCode.create().toCharArray())
        assertTrue("a replaced code still opens the older copy but is not called checked",
            runCatching { RecoveryRehearsal.run(ring, place, code.toCharArray(), 6) }.isFailure)
        assertTrue(verified().isEmpty())
    }
}
