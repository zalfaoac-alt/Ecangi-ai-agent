package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoPreviewLoaderTest {
    @Test fun maxStillAppliesWhenTheFallbackPickerIgnoresIt() {
        val selected = (1..100).toList()
        assertEquals((1..12).toList(), boundedPhotoSelection(selected) { true })
    }

    @Test fun ignoresDisallowedAndDuplicateSelectionsWithoutReplacingTheirOrder() {
        val selected = listOf("content:b", "file:private", "content:a", "content:b", "content:c")
        assertEquals(listOf("content:b", "content:a", "content:c"),
            boundedPhotoSelection(selected) { it.startsWith("content:") })
    }

    @Test fun limitsHowManyEntriesAreExamined() {
        var checked = 0
        val selected = boundedPhotoSelection((1..100).toList()) { checked++; false }
        assertTrue(selected.isEmpty())
        assertEquals(PHOTO_PREVIEW_MAX_ITEMS * 2, checked)
    }
}
