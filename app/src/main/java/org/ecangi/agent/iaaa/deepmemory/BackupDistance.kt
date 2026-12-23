package org.ecangi.agent.iaaa.deepmemory

import android.net.Uri

/** Whether losing the phone leaves a copy. Said honestly: a folder in the phone's own storage goes with the phone. */
internal object BackupDistance {
    private const val STORAGE = "com.android.externalstorage.documents"
    /** Android's own storage screens. */
    private val local = setOf(STORAGE, "com.android.providers.downloads.documents",
        "com.android.providers.media.documents")

    fun away(uri: Uri): Boolean = away(uri.authority, uri.pathSegments.getOrNull(1))

    /** Pure. A removable card or stick is the one storage volume that can be kept apart. */
    fun away(authority: String?, documentId: String?): Boolean = when (authority) {
        null -> false
        STORAGE -> documentId != null && !documentId.startsWith("primary:") && !documentId.startsWith("home:")
        else -> authority !in local
    }
}
