package org.ecangi.agent.cleanv2

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException

/**
 * PRV-08: the words of the pages of a PDF, read one page after the other while he already looks at it. The search
 * always knows how far it has come and which pages it could not read, so it never says "nothing" about an unread page.
 */
internal class PageWords(val count: Int, private val read: suspend (from: Int, each: (Int, String?) -> Unit) -> Unit) {
    private val texts = arrayOfNulls<String>(count)
    private val unreadable = BooleanArray(count)
    private var next = 0

    /** How many pages have been looked at; changes in steps, so the screen is not drawn anew for every page. */
    var searched by mutableIntStateOf(0)
        private set
    var finished by mutableStateOf(count == 0)
        private set

    fun text(page: Int): String {
        searched // a screen that shows these words is drawn again when more pages are read
        return texts.getOrNull(page).orEmpty()
    }

    /** Reads on from the last page read; a file whose words cannot be read at all leaves every page named as unread. */
    suspend fun readAll() {
        if (finished) return
        try {
            read(next) { page, text ->
                texts[page] = text
                unreadable[page] = text == null
                next = page + 1
                if (next % STEP == 0) searched = next
            }
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (_: Exception) {
            // The pages are still shown; the search says below that it does not reach them.
        }
        for (page in next until count) unreadable[page] = true
        searched = count
        finished = true
    }

    /** What the search does not cover, in his words; null when it covers every page. */
    fun gap(): String? {
        val looked = searched
        if (!finished) return tr("بُحث حتى الآن في %s من %s صفحة", looked, count)
        val failed = unreadable.count { it }
        val pictures = (0 until count).count { !unreadable[it] && texts[it].isNullOrBlank() }
        return listOfNotNull(
            if (failed > 0) tr("صفحات تعذّرت قراءة كلماتها: %s من %s. البحث لا يشملها.", failed, count) else null,
            if (pictures > 0) tr("صفحات بلا نص مكتوب (صور أو فارغة): %s من %s. البحث لا يشملها.", pictures, count) else null
        ).joinToString("\n").ifEmpty { null }
    }

    private companion object {
        const val STEP = 20
    }
}
