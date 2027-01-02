package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.R
import org.ecangi.agent.iaaa.deepmemory.PhoneTransferFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneTransferControlsTest {
    @Test fun exportRequiresMatchingPassphraseAndNeitherModeAllowsConcurrentLaunch() {
        assertFalse(transferActionEnabled(false, false, "synthetic", "different"))
        assertFalse(transferActionEnabled(false, false, "short", "short"))
        assertTrue(transferActionEnabled(false, false, "synthetic", "synthetic"))
        assertTrue(transferActionEnabled(true, false, "synthetic", ""))
        assertFalse(transferActionEnabled(true, true, "synthetic", ""))
        assertFalse(transferActionEnabled(false, true, "synthetic", "synthetic"))
    }

    @Test fun checklistAppearsOnlyWhenDataHasMoved() {
        assertEquals(R.string.transfer_exported, transferSuccessStatus(false, ""))
        assertEquals(R.string.transfer_restored, transferSuccessStatus(true, "Restore verified."))
        assertEquals(R.string.transfer_empty, transferSuccessStatus(true, "No memory records to restore."))
        assertTrue(transferShowsChecklist(R.string.transfer_exported))
        assertTrue(transferShowsChecklist(R.string.transfer_restored))
        assertFalse(transferShowsChecklist(R.string.transfer_empty))
        assertFalse(transferShowsChecklist(R.string.transfer_storage_failed))
    }

    @Test fun eachKnownFailureHasItsOwnStatusAndOversizeRetainsItsByteCount() {
        assertEquals(R.string.transfer_passphrase_failed,
            transferStatus(PhoneTransferFile.Failure.PASSPHRASE_OR_AUTHENTICATION))
        assertEquals(R.string.transfer_file_invalid, transferStatus(PhoneTransferFile.Failure.INVALID_FILE))
        assertEquals(R.string.transfer_restore_pending, transferStatus(PhoneTransferFile.Failure.RESTORE_PENDING))
        assertEquals(R.string.transfer_memory_unreadable, transferStatus(PhoneTransferFile.Failure.MEMORY_UNREADABLE))
        assertEquals(R.string.transfer_storage_failed, transferStatus(PhoneTransferFile.Failure.STORAGE_WRITE_FAILED))
        assertEquals(R.string.transfer_file_unreadable, transferStatus(PhoneTransferFile.Failure.FILE_UNREADABLE))
        assertEquals(R.string.transfer_size_exceeded, transferStatus(PhoneTransferFile.Failure.TOO_LARGE, false))
        assertEquals(R.string.transfer_size_read_limit, transferStatus(PhoneTransferFile.Failure.TOO_LARGE, true))
    }
}
