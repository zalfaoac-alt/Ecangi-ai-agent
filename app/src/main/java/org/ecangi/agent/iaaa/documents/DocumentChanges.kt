package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.FilePickerHelper
import org.ecangi.agent.cleanv2.VisionPicture
import org.ecangi.agent.iaaa.photos.PhotoEdit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Opens a document for changing, and makes the changed version beside the one before it. */
internal class DocumentChanges(private val files: DocumentFiles) {
    private companion object {
        const val LISTED = 40
        val EDITED = Regex("-edit(?:-\\d+)?$")

        /** A changed copy never bears the name of the file before it, so he can still ask for either. */
        fun copyName(stem: String): String = EDITED.replace(stem, "").take(50) + "-edit"
    }

    /** Without a name: the documents Eagle made, newest first. With one: its numbered parts, or its words. */
    fun open(name: String): JSONObject {
        if (name.isBlank()) return JSONObject().put("documents", JSONArray(list()))
        val file = found(name)
        val answer = JSONObject().put("file", file.name)
        return if (FilePickerHelper.isImage(file.name)) answer.put("editable", "picture").put("pixels",
            VisionPicture.size { file.inputStream() }.let { "${it.first}x${it.second}" })
        else source(file)?.let { source ->
            answer.put("title", source.title).put("version", source.version)
                .put("previous", source.previous).put("draft", source.draft).put("parts", DocumentEdit.outline(source))
        } ?: words(file, answer)
    }



    private fun listed(): List<File> = files.authored().listFiles().orEmpty()
        .filter { it.isFile && !it.name.startsWith(".") && it.canonicalFile == it }.sortedByDescending { it.lastModified() }



    private fun list(): List<JSONObject> = listed().take(LISTED).map { row(it, ::source) }

    /** Filter before reading version metadata or applying the visible-list cap. */
    suspend fun scopedList(permitted: suspend (String) -> Boolean): JSONObject {
        val rows = JSONArray()
        for (file in listed()) {
            if (permitted("created/${file.name}")) rows.put(row(file, ::source))
            if (rows.length() == LISTED) break
        }
        return JSONObject().put("documents", rows)
    }

    fun create(request: DocumentRequest, checkActive: () -> Unit): DocumentFiles.Receipt = saved(DocumentSource(
        request.format.extension, request.title, request.content, draft = request.draft), checkActive)

    /** The receipt of the new version, with what changed and how much stayed exactly as it was. */
    fun edit(arguments: JSONObject, checkActive: () -> Unit): JSONObject {
        val file = found(arguments.optString("file"))
        if (FilePickerHelper.isImage(file.name)) return picture(file, arguments, checkActive)
        val changes = DocumentChange.parse(arguments.optJSONArray("edits"))
        val status = DocumentRequest.requestedStatus(arguments).orEmpty()
        require(changes.isNotEmpty() || status.isNotBlank()) { "لا يوجد أي تعديل" }
        val source = source(file)
        val answer = if (source != null) {
            val edited = DocumentEdit.apply(source, changes)
            val draft = if (status.isBlank()) source.draft else status == DocumentSource.DRAFT
            val next = source.copy(title = edited.title, content = edited.content, version = source.version + 1,
                previous = file.name, draft = draft)
            DocumentProof.receipt(saved(next, checkActive)).put("version", next.version).put("draft", draft)
                .put("unchanged_parts", edited.untouched)
        } else {
            require(changes.isNotEmpty()) { "حدّد التعديل المطلوب على هذا الملف" }
            val format = format(file)
            val receipt = files.save(copyName(file.nameWithoutExtension), format.extension, checkActive) { staging ->
                FileWords.write(file, format, changes, staging)
            }
            DocumentProof.receipt(receipt).put("checks", JSONArray(receipt.checks))
        }
        return answer.put("previous", file.name).put("changes", changes.size)
    }

    private fun picture(file: File, arguments: JSONObject, checkActive: () -> Unit): JSONObject {
        val plan = PictureCopy.plan(file.extension, arguments)
        var made: PhotoEdit.Output? = null
        val receipt = files.save(copyName(file.nameWithoutExtension), PhotoEdit.extension(plan), checkActive) { staging ->
            made = PictureCopy.write(file, plan, staging, checkActive)
            listOf(PictureCopy.checked(staging, checkNotNull(made)))
        }
        return DocumentProof.receipt(receipt).put("checks", JSONArray(receipt.checks)).put("previous", file.name)
            .put("pixels", made?.let { "${it.width}x${it.height}" }).put("made_smaller", (made?.sample ?: 1) > 1)
    }

    private fun saved(source: DocumentSource, checkActive: () -> Unit): DocumentFiles.Receipt {
        val receipt = files.create(DocumentRequest.parse(source.arguments()), checkActive)
        // The document itself is saved and proven; without its source only its words can be changed later.
        val kept = receipt.readBack && runCatching {
            DocumentSource.save(files.authored(), receipt.file.substringAfterLast('/'), source, receipt.sha256)
        }.isSuccess
        return receipt.copy(sourceKept = kept)
    }

    private fun source(file: File): DocumentSource? =
        if (files.isAuthored(file)) DocumentSource.proven(files.authored(), file.name) else null

    private fun found(name: String): File {
        val matches = files.candidates(name)
        require(matches.size <= 1) { "يوجد أكثر من ملف بهذا الاسم؛ حدّد created/ أو ./ أمام الاسم." }
        return requireNotNull(matches.singleOrNull()) { "لم أجد ملفًا بهذا الاسم: ${name.take(DocumentChange.SAID)}" }
    }


}

private fun words(file: File, answer: JSONObject): JSONObject {
    val format = format(file)
    return answer.put("editable", "replace_text" + if (format == DocumentFormat.XLSX) ", set_cell" else "")
        .put("words", if (format == DocumentFormat.PDF) JSONArray() else FileWords.shown(file, format))
}

private fun format(file: File): DocumentFormat =
    requireNotNull(DocumentFormat.from(file.extension)) {
        "لا أستطيع تعديل هذا النوع من الملفات: ${file.extension}"
    }

private fun row(file: File, readSource: (File) -> DocumentSource?): JSONObject {
    val source = runCatching { readSource(file) }.getOrNull()
    return JSONObject().put("file", file.name).also { row ->
        if (source == null) row.put("version_and_draft", "unknown")
        else row.put("version", source.version).put("previous", source.previous).put("draft", source.draft)
    }
}
