package org.ecangi.agent.cleanv2

import android.content.Context
import org.ecangi.agent.iaaa.apps.ApprovalPreview
import org.ecangi.agent.iaaa.documents.DocumentsModule
import org.ecangi.agent.iaaa.promises.CommitmentPreview

/** The tools that can show the thing itself (a document, a commitment) rather than their input. */
internal object AppPreviews {
    fun of(tool: String, context: Context): ApprovalPreview? =
        DocumentsModule.approvalPreview(tool) ?: CommitmentPreview.of(tool, context)
}
