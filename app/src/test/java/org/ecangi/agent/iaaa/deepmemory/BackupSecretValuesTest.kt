package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupSecretValuesTest {
    @Test fun structuredCredentialFieldsNeverLeakTheirOpaqueOrNumericValues() {
        val raw = JSONObject("""{"id":"fact-reference","details":[{"api_key":"SYNTHETIC_OPAQUE_1","client_secret":"SYNTHETIC OPAQUE 2","authorization":"Bearer SYNTHETIC_OPAQUE_3","otp":876543,"normal":"ordinary","has_api_key":true}]}""")
        val safe = BackupSecretValues.objectCopy(raw)
        val row = safe.getJSONArray("details").getJSONObject(0)
        listOf("SYNTHETIC_OPAQUE_1","SYNTHETIC OPAQUE 2","SYNTHETIC_OPAQUE_3","876543").forEach {
            assertFalse(safe.toString(), it in safe.toString()) }
        assertEquals("fact-reference", safe.getString("id"))
        assertEquals("ordinary", row.getString("normal"))
        assertTrue(row.getBoolean("has_api_key"))
        assertTrue(row.isNull("otp"))
    }

    @Test fun quotedCredentialsAreMaskedWithoutLeavingTheirSecondWordBehind() {
        val input = """{"client_secret":"SYNTHETIC FIRST SECOND","refresh_token":"SYNTHETIC_OTHER"} note"""
        val redacted = BackupSecretValues.text(input)
        assertFalse(redacted, "SECOND" in redacted || "SYNTHETIC_OTHER" in redacted)
        assertTrue(redacted, "note" in redacted)
    }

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

    @Test fun unexpectedContainersAtIdentityKeysStillRedactNestedCredentials() {
        val secret = "SYNTHETIC_IDENTITY_FIELD_VALUE"
        val keys = listOf("id", "project", "contradicts", "slot")
        keys.forEach { key ->
            val inner = JSONObject().put("password", secret).put("keep", "ordinary")
            val source = JSONObject().put(key, inner)
            val safe = BackupSecretValues.objectCopy(source)
            assertFalse(safe.toString().contains(secret))
            assertEquals("ordinary", safe.getJSONObject(key).getString("keep"))
            val array = JSONObject().put(key, org.json.JSONArray().put(inner))
            assertFalse(BackupSecretValues.objectCopy(array).toString().contains(secret))
        }
        assertEquals("fact-reference", BackupSecretValues.objectCopy(JSONObject().put("id", "fact-reference"))
            .getString("id"))
    }
}
