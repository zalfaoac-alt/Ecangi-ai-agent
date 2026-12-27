package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.cite.SourceGroups

/** Counts the lines of a structured answer that are not backed by a source, for its single verification note. */
internal object SourceNote {
    private val BACKED_TYPES = setOf("analysis", "fact")

    fun unverified(lines: List<AnswerSourceFlow.Line>): Int = lines.count {
        it.type != "calc" && !(it.status == AnswerSourceFlow.Status.SUPPORTED && it.type in BACKED_TYPES)
    }
}

/** SRC-05 and SRC-11: what the owner should know about where the answer comes from; nothing when there is nothing to say. */
internal fun sourceNotes(support: SourceGroups.Support, usedPrivate: Boolean): List<String> = listOfNotNull(
    when (support) {
        SourceGroups.Support.ONE_SITE -> tr("كل المصادر من موقع واحد")
        SourceGroups.Support.SAME_TEXT -> tr("المواقع تنقل النص نفسه، فهي مصدر واحد")
        SourceGroups.Support.OVERLAP -> tr("بعض المواقع تنقل النص نفسه، ولا تثبت استقلاليتها")
        else -> null
    },
    if (usedPrivate) tr("فيه أيضاً معلومات خاصة بك، من ذاكرتك أو هاتفك أو تطبيقاتك، لا من مصادر منشورة") else null
)
