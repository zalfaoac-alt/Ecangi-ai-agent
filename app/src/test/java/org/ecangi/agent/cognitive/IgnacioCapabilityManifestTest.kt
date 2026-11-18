package org.ecangi.agent.cognitive

import org.junit.Assert.*
import org.junit.Test

class IgnacioCapabilityManifestTest {
    @Test fun recognizesThreeLanguagesWithoutSwallowingRegularTasks() {
        assertTrue(IgnacioCapabilityManifest.isCapabilityQuestion("ما هي صلاحياتك؟"))
        assertTrue(IgnacioCapabilityManifest.isCapabilityQuestion("ماذا تستطيع أن تفعل؟"))
        assertTrue(IgnacioCapabilityManifest.isCapabilityQuestion("What can you do?"))
        assertTrue(IgnacioCapabilityManifest.isCapabilityQuestion("Quelles sont tes capacités ?"))
        assertFalse(IgnacioCapabilityManifest.isCapabilityQuestion("افحص الصور المكررة"))
        assertFalse(IgnacioCapabilityManifest.isCapabilityQuestion("نظم لي ملفات PDF"))
    }

    @Test fun identityAndLimitsAreLocallyVerifiedAndNotInvented() {
        val actual = IgnacioCapabilityManifest.userVisibleAnswer()
        assertTrue(actual.contains("أندرويد"))
        assertTrue(actual.contains("Room"))
        assertTrue(actual.contains("WorkManager"))
        assertTrue(actual.contains("SHA-256"))
        assertTrue(actual.contains("موافقتك"))
        assertTrue(actual.contains("لا توجد عمليات نقل جماعية غير مراقبة"))
        assertTrue(actual.contains("البحث الحي"))
        assertTrue(actual.contains("مجلد تختاره أنت"))
    }
}
