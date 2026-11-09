package org.ecangi.agent

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.*

class TasksViewModel(app: Application) : AndroidViewModel(app) {
    private val engine = PersistentTaskEngine(app)
    val tasks: StateFlow<List<PersistentTask>> = engine.list()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
}
