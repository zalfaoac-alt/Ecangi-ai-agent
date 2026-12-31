package org.ecangi.agent.iaaa.photos

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore

/** Bind the observed trash state to the concrete row's identity and MediaStore version. */
internal object PhotoTrashReadback {
    enum class Outcome { VERIFIED, UNCHANGED, UNCONFIRMED }
    data class Snapshot(val target: String, val generationAdded: Long, val storeVersion: String, val trashed: Boolean) {
        fun valid() = target.isNotBlank() && generationAdded > 0 && storeVersion.isNotBlank()
    }

    fun classify(before: Snapshot?, after: Snapshot?, desired: Boolean): Outcome {
        if (before == null || after == null || !before.valid() || !after.valid() ||
            before.target != after.target || before.generationAdded != after.generationAdded ||
            before.storeVersion != after.storeVersion) return Outcome.UNCONFIRMED
        if (before.trashed == after.trashed) return Outcome.UNCHANGED
        return if (after.trashed == desired) Outcome.VERIFIED else Outcome.UNCONFIRMED
    }

    @android.annotation.TargetApi(30)
    fun snapshot(context: Context, resolver: ContentResolver, uri: Uri): Snapshot? = runCatching {
        val volume = uri.pathSegments.firstOrNull() ?: return null
        val version = MediaStore.getVersion(context, volume) ?: return null
        val columns = arrayOf(MediaStore.Images.Media.IS_TRASHED, MediaStore.MediaColumns.GENERATION_ADDED)
        val row = resolver.query(uri, columns, Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
        }, null)?.use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0) || cursor.isNull(1)) null
            else Snapshot(uri.toString(), cursor.getLong(1), version, cursor.getInt(0) == 1)
                .takeIf { it.valid() && !cursor.moveToNext() }
        } ?: return null
        row.takeIf { MediaStore.getVersion(context, volume) == version }
    }.getOrNull()
}
