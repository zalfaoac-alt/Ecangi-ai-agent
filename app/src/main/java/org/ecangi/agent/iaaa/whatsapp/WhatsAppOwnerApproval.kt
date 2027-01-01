package org.ecangi.agent.iaaa.whatsapp

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.UUID

/** The gateway verifies this proof separately from its bearer grant. No private key leaves Android Keystore. */
internal object WhatsAppOwnerApproval {
    private const val ALIAS = "eagle_whatsapp_owner_approval_v1"
    private const val STORE = "AndroidKeyStore"

    fun bytes(number: String, draft: JSONObject, issuedAt: Long, nonce: String): ByteArray {
        require(number.matches(Regex("[0-9]{5,30}")))
        val fields = listOf("eagle-wa-owner-v1", number, draft.getString("origin"), draft.getString("id"),
            draft.getString("recipient"), draft.getString("anchor"), draft.getString("text"),
            issuedAt.toString(), nonce)
        require(fields.all { Charsets.UTF_8.newEncoder().canEncode(it) })
        return fields.joinToString("") { "${it.length}:$it" }.toByteArray(Charsets.UTF_8)
    }

    private fun keyStore() = KeyStore.getInstance(STORE).apply { load(null) }

    /** Only the explicit pairing action generates a key. Public material may be copied into server configuration. */
    @Synchronized fun publicKey(): String {
        val ks = keyStore()
        if (!ks.containsAlias(ALIAS)) {
            val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE)
            generator.initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).build())
            generator.generateKeyPair()
        }
        val encoded = checkNotNull(keyStore().getCertificate(ALIAS)).publicKey.encoded
        return Base64.getEncoder().encodeToString(encoded)
    }

    /** Called only after the exact draft's one-shot owner approval. Missing enrollment fails closed. */
    fun proof(number: String, draft: JSONObject): JSONObject {
        val issuedAt = System.currentTimeMillis()
        val nonce = UUID.randomUUID().toString()
        val key = keyStore().getKey(ALIAS, null) as? java.security.PrivateKey
            ?: error("WhatsApp owner key is not paired")
        val signature = Signature.getInstance("SHA256withECDSA").apply {
            initSign(key)
            update(bytes(number, draft, issuedAt, nonce))
        }.sign()
        return JSONObject().put("issuedAt", issuedAt).put("nonce", nonce)
            .put("signature", Base64.getUrlEncoder().withoutPadding().encodeToString(signature))
    }
}
