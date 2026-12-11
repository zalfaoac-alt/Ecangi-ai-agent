package org.ecangi.agent.cleanv2.components

import java.util.Locale

/** Settings show whether each key is stored, never the key itself. */
object KeyStatusText {
    fun line(provider: String, present: Boolean, arabic: Boolean = Locale.getDefault().language == "ar"): String =
        if (arabic) "مفتاح $provider: " + if (present) "محفوظ" else "غير محفوظ"
        else "$provider key: " + if (present) "saved" else "missing"

    fun field(provider: String, arabic: Boolean) = if (arabic) "مفتاح $provider" else "$provider API key"
    fun save(provider: String, arabic: Boolean) = if (arabic) "حفظ مفتاح $provider" else "Save $provider key"
    fun saved(provider: String, arabic: Boolean) =
        if (arabic) "حُفظ مفتاح $provider بأمان" else "$provider key saved securely"

    fun failed(provider: String, type: String, arabic: Boolean, empty: Boolean) = when {
        !arabic -> "$provider key save failed: $type"
        empty -> "أدخل مفتاح $provider أولاً."
        else -> "تعذّر حفظ مفتاح $provider. تحقّق منه وحاول مجدداً."
    }

    fun settingsError(value: String, arabic: Boolean): String = when {
        !arabic -> value
        value == "Enter a key." -> "أدخل المفتاح أولاً."
        value == "Secure storage unavailable" -> "التخزين الآمن غير متاح."
        else -> "تعذّر حفظ المفتاح. تحقّق منه وحاول مجدداً."
    }
}
