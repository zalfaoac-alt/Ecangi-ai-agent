package org.ecangi.agent.iaaa.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ArchiveBackupTest {
    private val pass = "correct horse battery".toCharArray()
    private val records = listOf(
        ArchiveRecord.create("src:1", "message", "موعد الطبيب يوم الخميس", validAt = 10, recordedAt = 11, id = "a"),
        ArchiveRecord.create("src:2", "decision", "نحجز الفندق", validAt = 20, recordedAt = 21, id = "b", supersedes = "a"),
    )

    @Test fun encodeThenDecodeReturnsTheSameRecords() {
        assertEquals(records, ArchiveBackup.decode(ArchiveBackup.encode(records)))
    }

    @Test fun decodeRefusesARecordWhoseBodyWasAltered() {
        val tampered = ArchiveBackup.encode(records).replace("نحجز الفندق", "ألغِ الحجز")
        assertThrows(IllegalArgumentException::class.java) { ArchiveBackup.decode(tampered) }
    }

    @Test fun sealThenOpenReturnsThePlainText() {
        val plain = ArchiveBackup.encode(records).toByteArray(Charsets.UTF_8)
        assertEquals(plain.toList(), ArchiveBackup.open(ArchiveBackup.seal(plain, pass), pass).toList())
    }

    @Test fun wrongPassphraseIsRefused() {
        val sealed = ArchiveBackup.seal("x".repeat(40).toByteArray(), pass)
        assertThrows(Exception::class.java) { ArchiveBackup.open(sealed, "another passphrase".toCharArray()) }
    }

    @Test fun alteredCiphertextIsRefused() {
        val sealed = ArchiveBackup.seal("x".repeat(40).toByteArray(), pass)
        sealed[sealed.size - 1] = (sealed[sealed.size - 1].toInt() xor 1).toByte()
        assertThrows(Exception::class.java) { ArchiveBackup.open(sealed, pass) }
    }

    @Test fun shortPassphraseIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { ArchiveBackup.seal(ByteArray(4), "short".toCharArray()) }
    }
}
