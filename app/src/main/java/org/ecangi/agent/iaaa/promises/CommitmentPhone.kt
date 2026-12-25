package org.ecangi.agent.iaaa.promises

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant

/** The folders the owner picked in Android's own picker: read-only, and only as long as that permission stands. */
internal class PickedFolders(private val context: Context) : CommitmentFiles.Tree {
    private val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_SIZE)

    override fun root(picked: String): CommitmentFiles.Entry? {
        val tree = Uri.parse(picked)
        val allowed = context.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }
        val id = if (allowed) DocumentsContract.getTreeDocumentId(tree) else return null
        return rows(tree, DocumentsContract.buildDocumentUriUsingTree(tree, id))?.firstOrNull()
    }

    override fun children(picked: String, folder: CommitmentFiles.Entry): List<CommitmentFiles.Entry>? {
        val tree = Uri.parse(picked)
        val id = DocumentsContract.getDocumentId(Uri.parse(folder.uri))
        return rows(tree, DocumentsContract.buildChildDocumentsUriUsingTree(tree, id))
    }

    override fun holds(outer: CommitmentFiles.Entry, inner: CommitmentFiles.Entry): CommitmentFiles.Holding =
        CommitmentFolders.holds(outer.id, inner.id)

    private fun rows(tree: Uri, target: Uri): List<CommitmentFiles.Entry>? = try {
        context.contentResolver.query(target, columns, null, null, null)?.use { cursor ->
            generateSequence { if (cursor.moveToNext()) cursor else null }.map {
                val id = it.getString(0)
                CommitmentFiles.Entry(DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(),
                    tree.authority + ":" + id, it.getString(1).orEmpty(),
                    it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                    it.getLong(columns.indexOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED)),
                    it.getLong(columns.indexOf(DocumentsContract.Document.COLUMN_SIZE)))
            }.toList()
        }
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    override fun copy(entry: CommitmentFiles.Entry, target: File): Boolean = try {
        context.contentResolver.openInputStream(Uri.parse(entry.uri))?.use { from ->
            target.outputStream().use { to -> from.copyTo(to) }
            true
        } ?: false
    } catch (_: IOException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

/** The next two weeks of the owner's calendar, for conflicts only. It never leaves the phone. */
internal class CommitmentCalendar(private val context: Context) {
    companion object {
        private const val AHEAD_DAYS = 14L

        /** An event over midnight counts from its start to the end of that day; an all-day one takes no hour. */
        internal fun slot(title: String, from: Long, to: Long, allDay: Boolean): CalendarSlot {
            val start = Instant.ofEpochMilli(from).atZone(PromiseDueDate.beirut)
            val end = Instant.ofEpochMilli(to).atZone(PromiseDueDate.beirut)
            val sameDay = start.toLocalDate() == end.toLocalDate()
            return CalendarSlot(title, start.toLocalDate(), if (allDay) null else start.toLocalTime(),
                if (allDay || !sameDay) null else end.toLocalTime())
        }
    }

    fun read(now: Long): List<CalendarSlot>? {
        val granted = context.checkSelfPermission(Manifest.permission.READ_CALENDAR)
        if (granted != PackageManager.PERMISSION_GRANTED) return null
        val end = now + Duration.ofDays(AHEAD_DAYS).toMillis()
        val target = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now)
            ContentUris.appendId(it, end)
        }.build()
        val columns = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY)
        return context.contentResolver.query(target, columns, null, null, null)?.use { cursor ->
            generateSequence { if (cursor.moveToNext()) cursor else null }.map {
                slot(it.getString(0).orEmpty(), it.getLong(1), it.getLong(2),
                    it.getInt(columns.indexOf(CalendarContract.Instances.ALL_DAY)) != 0)
            }.toList()
        }
    }
}
