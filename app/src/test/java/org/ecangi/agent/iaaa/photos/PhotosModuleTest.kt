package org.ecangi.agent.iaaa.photos

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Test

class PhotosModuleTest {
    @Test fun theRightPermissionForEachAndroidVersion() {
        assertEquals(Manifest.permission.READ_MEDIA_IMAGES, PhotosModule.permissionFor(35))
        assertEquals(Manifest.permission.READ_EXTERNAL_STORAGE, PhotosModule.permissionFor(30))
    }
}
