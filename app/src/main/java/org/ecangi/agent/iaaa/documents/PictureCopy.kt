package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.VisionPicture
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.photos.PhotoEdit
import org.json.JSONObject
import java.io.File

/** IMG-13, IMG-14: a changed copy of a picture from the chat. The picture itself, and all he did not ask about, stay. */
internal object PictureCopy {
    val ENDINGS = setOf("jpg", "png", "webp")
    private const val KEPT_QUALITY = 95

    /** The changes he asked for; the copy keeps the kind of the picture unless he wants another. */
    fun plan(ending: String, arguments: JSONObject): PhotoEdit.Plan {
        val asked = arguments.optJSONObject("picture")
        require(asked != null && asked.length() > 0) { tr("حدّد التعديل المطلوب على الصورة") }
        val given = JSONObject(asked.toString())
        if (!given.has("format")) given.put("format", ending.lowercase().takeIf { it in ENDINGS } ?: "jpeg")
        if (!given.has("quality")) given.put("quality", KEPT_QUALITY)
        return PhotoEdit.parse(given)
    }

    fun write(file: File, plan: PhotoEdit.Plan, target: File, checkActive: () -> Unit): PhotoEdit.Output =
        target.outputStream().use { PhotoEdit.apply({ file.inputStream() }, plan, it, checkActive) }

    /** Opens the saved copy again and compares its size with what was drawn. */
    fun checked(copy: File, made: PhotoEdit.Output): String {
        val (width, height) = VisionPicture.size { copy.inputStream() }
        check(width == made.width && height == made.height) { tr("الصورة المحفوظة لا تطابق المطلوب") }
        return tr("فُتحت الصورة الجديدة وقياسها %s", "${width}x$height")
    }

    /** The changes in his words, for the approval window. */
    fun words(arguments: JSONObject): String {
        val asked = arguments.optJSONObject("picture") ?: JSONObject()
        val plan = asked.takeIf { it.length() > 0 }?.let { runCatching { PhotoEdit.parse(it) }.getOrNull() } ?: return ""
        return listOfNotNull(
            plan.cover.size.takeIf { it > 0 }?.let { tr("إخفاء %s من أجزاء الصورة بمربّع أسود", it) },
            plan.crop?.let { tr("قصّ الصورة") },
            plan.rotate.takeIf { it != 0 }?.let { tr("تدوير الصورة %s درجة", it) },
            tr("قلب الصورة كالمرآة").takeIf { plan.flip },
            tr("بالأبيض والأسود").takeIf { plan.grey },
            plan.brightness.takeIf { it != 0 }?.let { if (it > 0) tr("زيادة الإضاءة") else tr("تخفيف الإضاءة") },
            plan.contrast.takeIf { it != 0 }?.let { if (it > 0) tr("زيادة التباين") else tr("تخفيف التباين") },
            plan.maxSide?.let { tr("تصغيرها إلى %s نقطة على الأكثر", it) },
            plan.format.takeIf { asked.has("format") }?.let { tr("حفظها بصيغة %s", it.uppercase()) }
        ).joinToString("\n")
    }
}
