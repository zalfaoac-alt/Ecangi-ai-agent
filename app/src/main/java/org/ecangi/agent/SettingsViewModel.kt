package org.ecangi.agent

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class SettingsUiState(val provider: String = "gemini", val language: String = "en-US", val status: String = "")

class SettingsViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = ProviderSettings(app)
    private val mutable = MutableStateFlow(SettingsUiState(provider = prefs.selected()))
    val state: StateFlow<SettingsUiState> = mutable
    fun selectProvider(value: String) {
        prefs.select(value)
        mutable.value = mutable.value.copy(provider = value)
    }
    fun selectLanguage(value: String) { mutable.value = mutable.value.copy(language = value) }
    fun status(value: String) { mutable.value = mutable.value.copy(status = value) }
    fun saveKey(key: String): Boolean {
        val provider = mutable.value.provider
        val store = GroqKeyStore(getApplication(), provider)
        store.save(key)
        check(store.read() == key)
        status("$provider key saved and verified locally")
        return true
    }
}
