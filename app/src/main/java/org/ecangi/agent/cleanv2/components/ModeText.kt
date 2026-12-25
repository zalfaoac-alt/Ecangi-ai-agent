package org.ecangi.agent.cleanv2.components

import androidx.annotation.StringRes
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.provider.ProviderMode

/** What the owner reads for each choice. */
internal enum class ModeText(val mode: ProviderMode, @StringRes val label: Int, @StringRes val help: Int) {
    AUTO(ProviderMode.AUTO, R.string.provider_mode_auto, R.string.provider_mode_auto_help),
    PAID(ProviderMode.PAID_ONLY, R.string.provider_mode_paid_only, R.string.provider_mode_paid_only_help),
    FREE(ProviderMode.FREE_ONLY, R.string.provider_mode_free_only, R.string.provider_mode_free_only_help);

    /** He can always stop the paid provider. Without a free service he reads what that means. */
    fun helpNow(freeReady: Boolean): Int = if (this == FREE && !freeReady) R.string.provider_mode_free_missing else help

    companion object {
        /** Null for the setting of before, which has no name of its own here. */
        fun of(mode: ProviderMode): ModeText? = entries.firstOrNull { it.mode == mode }
    }
}
