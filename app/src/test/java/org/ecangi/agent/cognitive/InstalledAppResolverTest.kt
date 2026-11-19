package org.ecangi.agent.cognitive

import org.junit.Assert.*
import org.junit.Test

class InstalledAppResolverTest {
    private val apps = listOf(
        InstalledAppResolver.App("Photos", "com.google.android.apps.photos"),
        InstalledAppResolver.App("Camera", "com.oem.camera"),
        InstalledAppResolver.App("Gallery", "com.oem.gallery")
    )

    @Test fun arabicAliasResolvesGooglePhotosWithoutPackageNameFromOwner() {
        assertEquals("com.google.android.apps.photos",
            InstalledAppResolver.matchCandidates(apps, "فوتو").single().packageName)
    }
    @Test fun englishNameAndGalleryAlias() {
        assertEquals("com.google.android.apps.photos",
            InstalledAppResolver.matchCandidates(apps, "Photos").single().packageName)
        assertEquals("com.oem.gallery",
            InstalledAppResolver.matchCandidates(apps, "المعرض").single().packageName)
    }
    @Test fun unknownDoesNotArbitrarilyPickAnotherApp() {
        assertTrue(InstalledAppResolver.matchCandidates(apps, "Uninstalled Something").isEmpty())
    }
}
