package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.Formats
import org.ecangi.agent.iaaa.documents.DocumentFiles
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** PRV-13: where a file on this phone comes from: Eagle made it, or he brought it, and when. */
internal object FileOrigin {
    fun madeByEagle(file: File, filesDir: File): Boolean = file.canonicalFile.parentFile in
        setOf(DocumentFiles.directory(filesDir).canonicalFile, File(filesDir, "agent_outputs").canonicalFile)

    fun words(file: File, filesDir: File, zone: ZoneId = ZoneId.systemDefault()): String {
        if (!file.isFile) return ""
        val at = Formats.formatter("MMM d, uuuu h:mm a").format(Instant.ofEpochMilli(file.lastModified()).atZone(zone))
        return if (madeByEagle(file, filesDir)) tr("أنشأه Eagle · %s", at) else tr("أرفقته أنت · %s", at)
    }
}
