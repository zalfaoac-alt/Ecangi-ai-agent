package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.ecangi.agent.iaaa.promises.CommitmentRuntime

/**
 * Android remembers every folder or file he opened to Eagle until Eagle gives it back. When he takes one off a list it
 * is given back here, unless another choice of his still needs it.
 */
internal object FolderGrants {
    /** Pure: the places of [removed] that nothing in [inUse] needs any more. */
    fun unused(removed: Collection<String>, inUse: Collection<String>): Set<String> = removed.toSet() - inUse.toSet()

    /** Called after the new choice is saved. What could not be given back stays as it was; the choice is not undone. */
    fun giveBack(context: Context, removed: Collection<String>) {
        if (removed.isEmpty()) return
        val inUse = runCatching { inUse(context) }.getOrNull() ?: return   // unknown: better kept than a copy that fails
        val held = context.contentResolver.persistedUriPermissions.associateBy { it.uri.toString() }
        unused(removed, inUse).mapNotNull(held::get).forEach { grant ->
            val read = if (grant.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0
            val write = if (grant.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0
            runCatching { context.contentResolver.releasePersistableUriPermission(grant.uri, read or write) }
        }
    }

    private fun inUse(context: Context): Set<String> {
        val followed = CommitmentRuntime.get(context).states.load().settings
        val ledger = BackupLedger(context)
        return followed.allowedFolders + followed.blockedFolders +
            BackupTarget.entries.flatMap { ledger.uris(it).map(Uri::toString) }
    }
}
