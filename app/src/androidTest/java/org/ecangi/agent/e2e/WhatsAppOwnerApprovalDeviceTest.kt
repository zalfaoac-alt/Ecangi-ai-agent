package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.iaaa.whatsapp.WhatsAppOwnerApproval
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

@RunWith(AndroidJUnit4::class)
class WhatsAppOwnerApprovalDeviceTest {
    @Test fun keystoreSignatureBindsOwnerApprovedExactDraft() {
        val publicKey = KeyFactory.getInstance("EC").generatePublic(
            X509EncodedKeySpec(Base64.getDecoder().decode(WhatsAppOwnerApproval.publicKey())))
        val draft = JSONObject().put("id", "fixture-draft-0001").put("recipient", "96170000123")
            .put("anchor", "wamid.fixture").put("text", "نصّ").put("origin", "https://owner.example")
        val proof = WhatsAppOwnerApproval.proof("1234567890", draft)
        fun verify(value: JSONObject): Boolean = Signature.getInstance("SHA256withECDSA").run {
            initVerify(publicKey)
            update(WhatsAppOwnerApproval.bytes("1234567890", value, proof.getLong("issuedAt"),
                proof.getString("nonce")))
            verify(Base64.getUrlDecoder().decode(proof.getString("signature")))
        }
        assertTrue(verify(draft))
        assertFalse(verify(JSONObject(draft.toString()).put("text", "Changed")))
    }
}
