package org.ecangi.agent.cleanv2.components

import androidx.annotation.StringRes
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.deepmemory.BackupProblem
import org.ecangi.agent.iaaa.deepmemory.BackupTarget
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.deepmemory.Missing
import org.ecangi.agent.iaaa.deepmemory.TargetStatus

/** Pure: which sentence stands for each state, so none is ever shown as a code. */
internal object RecoveryText {
    @StringRes fun of(m: Missing): Int = when (m) {
        Missing.SECOND_CREDENTIAL -> R.string.recovery_m_second_credential
        Missing.CREDENTIAL_CHECK -> R.string.recovery_m_credential_check
        Missing.SECOND_COPY -> R.string.recovery_m_second_copy
        Missing.COPY_AWAY_FROM_PHONE -> R.string.recovery_m_copy_away_from_phone
        Missing.FRESH_COPY -> R.string.recovery_m_fresh_copy
        Missing.BACKUP_WORKS -> R.string.recovery_m_backup_works
    }

    @StringRes fun of(p: BackupProblem): Int = when (p) {
        BackupProblem.NO_CREDENTIAL -> R.string.recovery_p_no_credential
        BackupProblem.RESTORE_PENDING -> R.string.recovery_p_restore_pending
        BackupProblem.MEMORY_UNREADABLE -> R.string.recovery_p_memory_unreadable
        BackupProblem.TOO_LARGE -> R.string.recovery_p_too_large
        BackupProblem.NOT_COMPLETE -> R.string.recovery_p_not_complete
        BackupProblem.PHONE_FULL -> R.string.recovery_p_phone_full
    }

    @StringRes fun of(c: Credential): Int = when (c) {
        Credential.PASSPHRASE -> R.string.recovery_passphrase
        Credential.CODE_ONE -> R.string.recovery_code_one
        Credential.CODE_TWO -> R.string.recovery_code_two
    }

    @StringRes fun of(t: BackupTarget): Int = when (t) {
        BackupTarget.PHONE -> R.string.recovery_phone
        BackupTarget.FOLDER -> R.string.recovery_folder
        BackupTarget.SECOND_FOLDER -> R.string.recovery_second_folder
        BackupTarget.CLOUD -> R.string.recovery_cloud
        BackupTarget.OFFLINE -> R.string.recovery_offline
    }

    /** The sentence and the moment it speaks of (0 = none). A failure is said before an older success. */
    fun state(s: TargetStatus): Pair<Int, Long> = when {
        s.failingSince > 0 -> R.string.recovery_failing to s.failingSince
        s.okAt > 0 -> R.string.recovery_last to s.okAt
        else -> R.string.recovery_never to 0L
    }
}
