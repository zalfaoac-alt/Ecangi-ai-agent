package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.live.LiveExecutionJournal

/**
 * STR-02, STR-03, STR-15: what Eagle is doing at this moment, in plain words. It follows the tool that is really
 * executing, never a timer or a guess: when no tool runs, nothing is claimed.
 */
internal object TurnActivity {
    fun text(tool: String): String = tr(arabic(tool))

    /** The names are Eagle's own tool names, fixed in the code; a tool without a line gets the general one. */
    internal fun arabic(tool: String): String = known[tool] ?: known.entries.firstOrNull { (prefix, _) ->
        prefix.endsWith("_") && tool.startsWith(prefix)
    }?.value ?: GENERAL

    const val GENERAL = "يستخدم إحدى أدواته…"

    private val known = mapOf(
        "web_search" to "يبحث في الإنترنت…",
        "read_web_page" to "يقرأ صفحة من الإنترنت…",
        "creative_insight" to "يجري بحثاً معمّقاً…",
        "youtube_video" to "يشاهد الفيديو…",
        "read_saved_file" to "يقرأ الملف…",
        "read_document" to "يقرأ الملف…",
        "open_document" to "يقرأ الملف…",
        "save_to_file" to "يكتب الملف…",
        "create_document" to "يكتب الملف…",
        "edit_document" to "يعدّل الملف…",
        "arithmetic" to "يحسب…",
        "get_time" to "ينظر إلى الساعة…",
        "think_deeply" to "يفكّر بعمق…",
        "understand_request" to "يرتّب فهمه لطلبك…",
        "council_ask" to "يستشير أكثر من نموذج…",
        "remember" to "يحفظ في الذاكرة…",
        "learn_lesson" to "يحفظ في الذاكرة…",
        "forget" to "ينقل من الذاكرة إلى السلة…",
        "recall" to "يبحث في الذاكرة…",
        "research_library" to "يبحث في مكتبة بحوثه…",
        "use_skill" to "يراجع كيف أنجز عملاً مثله…",
        "check_link" to "يفحص الرابط…",
        "connect_dots" to "يبحث في الذاكرة…",
        "gmail_send" to "يرسل البريد…",
        "gmail_reply" to "يرسل البريد…",
        "gmail_" to "يقرأ البريد…",
        "composio_" to "يعمل في تطبيق متصل…",
        "mcp_" to "يعمل في خدمة متصلة…",
        "photos_" to "يعمل على الصور…",
        "screen_" to "يعمل على الشاشة…",
        "open_app" to "يفتح التطبيق…",
        "read_calendar" to "يقرأ المواعيد…",
        "add_calendar_event" to "يضيف موعداً…",
        "find_contact" to "يبحث في جهات الاتصال…",
        "read_notifications" to "يقرأ الإشعارات…",
        "remind_at" to "يضبط التذكير…",
        "watch_" to "يرتّب ما يراقبه لك…",
        "schedule_daily" to "يضبط التذكير…",
        "set_alarm" to "يضبط المنبّه…",
        "set_timer" to "يضبط المنبّه…"
    )
}

@Composable
internal fun turnActivity(journal: LiveExecutionJournal?, writing: Boolean) {
    val tool = journal?.let { live ->
        val now by live.activity.collectAsState(Dispatchers.Main.immediate)
        now
    }
    val doing = tool?.let(TurnActivity::text) ?: tr("يكتب الجواب…").takeIf { writing }
    Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.chat_thinking), color = MaterialTheme.colorScheme.primary)
        if (doing != null) Text(doing, Modifier.weight(1f).testTag("eagle-turn-activity")
            .semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
