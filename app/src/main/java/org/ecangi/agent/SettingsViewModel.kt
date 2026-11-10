package org.ecangi.agent

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class SettingsUiState(val provider: String = "groq", val language: String = "en-US", val status: String = "", val keySaved: Boolean = false, val providerEnabled: Map<String, Boolean> = emptyMap())

class SettingsViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = ProviderSettings(app)
    private val languagePrefs = app.getSharedPreferences("ignacio_ui", 0)
    private val mutable = MutableStateFlow(SettingsUiState(provider = prefs.selected(), language = languagePrefs.getString("language", "") ?: ""))
    val state: StateFlow<SettingsUiState> = mutable
    private val providerNames = listOf("gemini", "groq", "openrouter", "cloudflare", "deepseek")
    init {
        refreshProviderStates()
        refreshSavedKeyStatus()
    }
    fun refreshProviderStates() {
        mutable.value = mutable.value.copy(providerEnabled = providerNames.associateWith { prefs.enabled(it) })
    }
    fun setProviderEnabled(provider: String, enabled: Boolean) {
        require(provider in providerNames)
        prefs.setEnabled(provider, enabled)
        refreshProviderStates()
    }
    private fun refreshSavedKeyStatus() {
        val provider = mutable.value.provider
        val saved = runCatching { GroqKeyStore(getApplication(), provider).read().isNotBlank() }.getOrDefault(false)
        mutable.value = mutable.value.copy(keySaved = saved)
    }
    fun selectProvider(value: String) {
        prefs.select(value)
        mutable.value = mutable.value.copy(provider = value)
        refreshSavedKeyStatus()
    }
    fun selectLanguage(value: String) {
        languagePrefs.edit().putString("language", value).apply()
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(value))
        mutable.value = mutable.value.copy(language = value)
    }
    fun status(value: String) { mutable.value = mutable.value.copy(status = value) }
    fun saveKey(key: String): Boolean {
        val provider = mutable.value.provider
        if (!ApiKeyFormat.isValid(provider, key)) {
            status("Invalid key format")
            return false
        }
        val store = GroqKeyStore(getApplication(), provider)
        store.save(key)
        check(store.read() == key)
        // A successfully saved Groq key must also be the active chat provider.
        if (provider == "groq") prefs.select("groq")
        mutable.value = mutable.value.copy(provider = prefs.selected())
        refreshSavedKeyStatus()
        status("$provider key saved and verified locally")
        return true
    }
}
