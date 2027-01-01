package org.ecangi.agent.iaaa.photos

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Test

class PhotosModuleTest {
    @Test fun theRightPermissionForEachAndroidVersion() {
        assertEquals(Manifest.permission.READ_MEDIA_IMAGES, PhotosModule.permissionFor(35))
        assertEquals(Manifest.permission.READ_EXTERNAL_STORAGE, PhotosModule.permissionFor(30))
    }
    @Test fun selectedPhotoPermissionIsAnAlternativeNotABypass() {
        val selected = "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
        val full = Manifest.permission.READ_MEDIA_IMAGES
        for (sdk in listOf(34, 35)) {
            val permissions = PhotosModule.permissionsFor(sdk)
            assertEquals(listOf(full, selected), permissions)
            assertEquals(true, PhotosModule.hasPhotoPermission(permissions) { it == selected })
            assertEquals(true, PhotosModule.hasPhotoPermission(permissions) { it == full })
            assertEquals(false, PhotosModule.hasPhotoPermission(permissions) { false })
        }
        assertEquals(listOf(full), PhotosModule.permissionsFor(33))
        assertEquals(false, PhotosModule.hasPhotoPermission(PhotosModule.permissionsFor(33)) { it == selected })
    }
}
