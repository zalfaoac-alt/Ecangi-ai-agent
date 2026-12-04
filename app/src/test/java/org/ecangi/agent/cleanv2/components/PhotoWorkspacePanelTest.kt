package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoWorkspacePanelTest {
    @Test fun pickerDoesNotCompeteWithAnApprovalOrAnExistingPicker() {
        assertTrue(photoWorkspaceCanOpen(approvalDialogOpen = false, pickerPending = false))
        assertFalse(photoWorkspaceCanOpen(approvalDialogOpen = true, pickerPending = false))
        assertFalse(photoWorkspaceCanOpen(approvalDialogOpen = false, pickerPending = true))
    }
}
