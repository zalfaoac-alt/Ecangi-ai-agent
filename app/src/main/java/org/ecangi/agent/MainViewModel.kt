package org.ecangi.agent

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.StateFlow

class MainViewModel : ViewModel() {
    val approvalRequest: StateFlow<ApprovalRequest?> = SovereignApprovalGate.requests
    fun respond(id: String, approved: Boolean) = SovereignApprovalGate.respond(id, approved)
}
