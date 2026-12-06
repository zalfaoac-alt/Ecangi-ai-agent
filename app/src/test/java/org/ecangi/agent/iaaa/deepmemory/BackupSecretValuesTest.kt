package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BackupSecretValuesTest {
    @Test fun keepsStructureAndIdentifiersWhileRedactingNestedTextAndQueryCredentials() {
        val raw = JSONObject("""{"id":"fact-123","details":[{"covered":3,"key":"API key: PrivateFixture","url":"https://example.test/?token=HiddenToken&ok=1"}],"empty":null}""")
        val copy = BackupSecretValues.objectCopy(raw)
        assertEquals("fact-123", copy.getString("id"))
        assertEquals(3, copy.getJSONArray("details").getJSONObject(0).getInt("covered"))
        assertFalse(copy.toString().contains("PrivateFixture"))
        assertFalse(copy.toString().contains("HiddenToken"))
        assertTrue(copy.toString().contains("ok=1"))
        assertTrue(copy.isNull("empty"))
        assertTrue(raw.toString().contains("HiddenToken"))
        assertNull(BackupSecretValues.verification("malformed password: DoNotExport"))
    }

    @Test fun aRedactedResearchSnapshotDoesNotPreserveItsPositiveEvidenceBadge() {
        val clean = """{"v":2,"mode":"RESEARCH","answer":"The fixture was public."}"""
        val secret = """{"v":2,"mode":"RESEARCH","answer":"Fixture API key: SecretToken."}"""
        assertEquals(JSONObject(clean).toString(), BackupSecretValues.verification(clean))
        val masked = BackupSecretValues.verification(secret)
        assertEquals("redacted-source-verification", masked)
        assertNull(org.ecangi.agent.iaaa.cite.VerificationCodec.decode(masked))
    }
}
