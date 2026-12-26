package org.ecangi.agent.cleanv2.components

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.Formats

/** LNG-15: the menu's three choices of how times, dates and numbers are written, kept on this phone. */
internal object FormatChoice {
    private const val PREFS = "eagle_formats"

    /** The choice in use; changing it redraws the open conversation. */
    var style by mutableStateOf(Formats.style)
        private set

    fun nextClock(s: Formats.Style) = s.copy(clock = after(s.clock, Formats.Clock.entries))
    fun nextDates(s: Formats.Style) = s.copy(dates = after(s.dates, Formats.Dates.entries))
    fun nextNumbers(s: Formats.Style) = s.copy(numbers = after(s.numbers, Formats.Numbers.entries))

    private fun <E : Enum<E>> after(now: E, all: List<E>): E = all[(now.ordinal + 1) % all.size]

    /** Only known choices are accepted from storage. */
    fun valid(clock: String?, dates: String?, numbers: String?) = Formats.Style(
        Formats.Clock.entries.firstOrNull { it.name == clock } ?: Formats.Clock.TWELVE,
        Formats.Dates.entries.firstOrNull { it.name == dates } ?: Formats.Dates.AS_IS,
        Formats.Numbers.entries.firstOrNull { it.name == numbers } ?: Formats.Numbers.POINT)

    /** Each menu line shows one example written that way. */
    fun clockTitle(s: Formats.Style) =
        tr("الوقت: %s", if (s.clock == Formats.Clock.TWELVE) "9:30 PM" else "21:30")

    fun datesTitle(s: Formats.Style) = tr("التاريخ: %s", when (s.dates) {
        Formats.Dates.AS_IS -> tr("كما هو في كل شاشة")
        Formats.Dates.DAY_FIRST -> "31/12/2026"
        Formats.Dates.YEAR_FIRST -> "2026-12-31"
        Formats.Dates.MONTH_NAME -> "Dec 31, 2026"
    })

    fun numbersTitle(s: Formats.Style) = tr("الأرقام: %s", Formats.show("1,250.50", s))

    private fun store(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context) {
        style = store(context).run { valid(getString("clock", null), getString("dates", null), getString("numbers", null)) }
        Formats.style = style
    }

    fun set(context: Context, chosen: Formats.Style) {
        style = chosen
        Formats.style = chosen
        store(context).edit().putString("clock", chosen.clock.name).putString("dates", chosen.dates.name)
            .putString("numbers", chosen.numbers.name).apply()
    }
}

/** One tap on a line moves to the next way of writing. */
@Composable
internal fun formatEntries() {
    val context = LocalContext.current
    val now = FormatChoice.style
    listOf(
        Triple("drawer-clock", FormatChoice.clockTitle(now), FormatChoice.nextClock(now)),
        Triple("drawer-dates", FormatChoice.datesTitle(now), FormatChoice.nextDates(now)),
        Triple("drawer-numbers", FormatChoice.numbersTitle(now), FormatChoice.nextNumbers(now))
    ).forEach { (tag, title, next) ->
        NavigationDrawerItem(
            label = { Text(title) },
            icon = { Icon(Icons.Default.Schedule, contentDescription = null) },
            selected = false, modifier = Modifier.testTag(tag),
            onClick = { FormatChoice.set(context, next) })
    }
}
