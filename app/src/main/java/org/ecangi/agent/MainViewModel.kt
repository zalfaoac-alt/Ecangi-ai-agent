package org.ecangi.agent

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Startup rehydration reads persisted approvals; never auto-executes a recovered plan. */
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val dao = SovereignDatabase.get(application).dao()
    private val pending = MutableStateFlow<ApprovalRequest?>(null)
    val approvalRequest = pending.asStateFlow()
    init {
        viewModelScope.launch {
            dao.pendingApprovalFlow().collect { plan ->
                pending.value = plan?.let {
                    val json = JSONObject(it.planJson)
                    ApprovalRequest(it.taskId, json.optString("tool"),
                        json.optString("destination"), json.optString("content"))
                }
            }
        }
    }
    fun respond(id: String, approved: Boolean) {
        viewModelScope.launch {
            val next = if (approved) "APPROVED" else "REJECTED"
            dao.transitionApproval(id, "WAITING_FOR_APPROVAL", next)
        }
    }
}
