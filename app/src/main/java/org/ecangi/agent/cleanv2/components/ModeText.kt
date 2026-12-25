package org.ecangi.agent.cleanv2.components

import androidx.annotation.StringRes
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.provider.ProviderMode

/** What the owner reads for each choice. */
internal enum class ModeText(val mode: ProviderMode, @StringRes val label: Int, @StringRes val help: Int) {
    AUTO(ProviderMode.AUTO, R.string.provider_mode_auto, R.string.provider_mode_auto_help),
    PAID(ProviderMode.PAID_ONLY, R.string.provider_mode_paid_only, R.string.provider_mode_paid_only_help),
    FREE(ProviderMode.FREE_ONLY, R.string.provider_mode_free_only, R.string.provider_mode_free_only_help);

    /** "Free only" without a free service would leave him without any answer. */
    fun selectable(freeReady: Boolean): Boolean = this != FREE || freeReady

    companion object {
        /** Null for the setting of before, which has no name of its own here. */
        fun of(mode: ProviderMode): ModeText? = entries.firstOrNull { it.mode == mode }
    }
}
