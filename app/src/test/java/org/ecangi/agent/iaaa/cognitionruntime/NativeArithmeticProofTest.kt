package org.ecangi.agent.iaaa.cognitionruntime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeArithmeticProofTest {
    @Test fun onlyExactOwnerExpressionCanProduceDecisiveProof() = runBlocking {
        val proof = NativeArithmeticProof.forQuestion("125 * 16")!!
        assertTrue(proof.check("2000")!!.passed)
        assertFalse(proof.check("2001")!!.passed)
        assertNull(proof.check("2000 dollars"))
        assertNull(proof.check("2e3"))
        assertNull(proof.check("1e999999999"))
        assertNull(NativeArithmeticProof.forQuestion("Is 125 * 16 the cost?"))
        assertNull(NativeArithmeticProof.forQuestion("1/3"))
        assertNull(NativeArithmeticProof.forQuestion("1/0"))
    }
}
