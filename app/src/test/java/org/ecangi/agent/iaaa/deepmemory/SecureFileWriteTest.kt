package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Before
import org.junit.After
import java.io.File
import java.nio.file.Files

class SecureFileWriteTest {
    private val key=javax.crypto.spec.SecretKeySpec(ByteArray(32){52},"AES")
    @Before fun prepare(){DeviceKey.override={key};SecureJson.vault=null}
    @After fun reset(){DeviceKey.override=null;SecureJson.setAside=null;SecureJson.recovered=null}
    @Test fun stagedGenerationsCommitUnderExactlyOneDecision() {
        val file=File(Files.createTempDirectory("file-write").toFile(),"local.json")
        SecureJson.write(file,"[1]")
        var gates=0
        assertTrue(SecureJson.writeWhen(file,"[2]",CommitGate { commit -> gates++;commit();true }))
        assertEquals(1,gates)
        assertEquals("[2]",SecureJson.text(file))
        assertEquals("[1]",SecureJson.text(File(file.path+".prev")))
        assertFalse(SecureJson.writeWhen(file,"[3]",CommitGate { gates++;false }))
        assertEquals(2,gates)
        assertEquals("[2]",SecureJson.text(file))
        assertEquals("[1]",SecureJson.text(File(file.path+".prev")))
    }
}
