package org.ecangi.agent.iaaa.deepmemory

import android.net.Uri

/**
 * Whether losing the phone leaves a copy. Said honestly: a folder in the phone's own storage goes with the phone, and
 * an app that is not known to keep files elsewhere (a file manager answers the same calls) is not taken for a cloud.
 */
internal object BackupDistance {
    private const val STORAGE = "com.android.externalstorage.documents"
    /** The document services of Drive, Dropbox, OneDrive, Box, Nextcloud and ownCloud. */
    private val clouds = setOf("com.google.android.apps.docs.storage", "com.google.android.apps.docs.storage.legacy",
        "com.dropbox.product.android.dbapp.document_provider.documents", "com.dropbox.android.document",
        "com.microsoft.skydrive.content.StorageAccessProvider", "com.box.android.documents",
        "org.nextcloud.documents", "org.owncloud.documents")

    fun away(uri: Uri): Boolean = away(uri.authority, uri.pathSegments.getOrNull(1))

    /** Pure. A removable card or stick is the one storage volume that can be kept apart. */
    fun away(authority: String?, documentId: String?): Boolean = when (authority) {
        null -> false
        STORAGE -> documentId?.takeIf { ':' in it }?.substringBefore(':')?.let { volume ->
            volume.isNotBlank() && !volume.equals("primary", ignoreCase = true) && !volume.equals("home", ignoreCase = true)
        } == true
        else -> authority in clouds
    }

    /** Which place this is, so that one place chosen twice is never counted as two copies. */
    fun place(uri: Uri): String = "${uri.authority}|${uri.pathSegments.getOrNull(1)}"

    /** Pure: the same place, or one inside the other. */
    fun together(a: Set<String>, b: Set<String>): Boolean =
        a.any { x -> b.any { x == it || inside(x, it) || inside(it, x) } }

    private fun inside(a: String, b: String) = a.startsWith(if (b.endsWith(":")) b else "$b/")
}
