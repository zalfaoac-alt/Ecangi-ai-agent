package org.ecangi.agent.iaaa.photos

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoLibraryTest {
    @Test fun albumsLiveUnderPictures() = assertEquals("Pictures/عرس ريتا/", PhotoLibrary.albumPath("عرس ريتا"))
}
