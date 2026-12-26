package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.latin
import org.ecangi.agent.cleanv2.words
import java.util.Locale

/** Settings show whether each key is stored, never the key itself. */
object KeyStatusText {
    /** The sealed storage does not open now, so nothing can be said about which keys it holds. */
    const val CLOSED = "The keys do not open right now. None was deleted. Try again shortly."
    private const val CLOSED_AR = "خزنة المفاتيح لا تُفتح الآن. مفاتيحك لم تُحذف. أعد المحاولة بعد قليل."

    fun line(provider: String, present: Boolean, arabic: Boolean, closed: Boolean): String = when {
        !closed -> line(provider, present, arabic)
        else -> words(arabic, "مفتاح %s: ", provider) + if (arabic) CLOSED_AR else latin(CLOSED_AR, CLOSED)
    }

    fun line(provider: String, present: Boolean, arabic: Boolean = Locale.getDefault().language == "ar"): String =
        words(arabic, "مفتاح %s: ", provider) + if (present) words(arabic, "محفوظ") else words(arabic, "غير محفوظ")

    fun field(provider: String, arabic: Boolean) = words(arabic, "مفتاح %s", provider)
    fun save(provider: String, arabic: Boolean) = words(arabic, "حفظ مفتاح %s", provider)
    fun saved(provider: String, arabic: Boolean) =
        words(arabic, "حُفظ مفتاح %s بأمان", provider)

    fun failed(provider: String, type: String, arabic: Boolean, empty: Boolean) = when {
        !arabic -> words(false, "تعذّر حفظ مفتاح %s: ", provider) + type
        empty -> "أدخل مفتاح $provider أولاً."
        else -> "تعذّر حفظ مفتاح $provider. تحقّق منه وحاول مجدداً."
    }

    fun settingsError(value: String, arabic: Boolean): String = when {
        value == CLOSED -> if (arabic) CLOSED_AR else latin(CLOSED_AR, CLOSED)
        value == "Enter a key." -> words(arabic, "أدخل المفتاح أولاً.")
        value == "Secure storage unavailable" -> words(arabic, "التخزين الآمن غير متاح.")
        !arabic -> value
        else -> "تعذّر حفظ المفتاح. تحقّق منه وحاول مجدداً."
    }
}
