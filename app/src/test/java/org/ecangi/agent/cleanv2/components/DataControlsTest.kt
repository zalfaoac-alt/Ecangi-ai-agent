package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.DataErasure.Area
import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertTrue
import org.junit.Test

class DataControlsTest {
    @Test fun beforeDeletingHeReadsWhatGoesHowMuchAndWhatStays() = speaking("en") {
        Area.values().forEach { area ->
            val said = erasureWarning(area, 12)
            assertTrue(said, "12" in said && "cannot be undone" in said)
            assertTrue(said, if (area == Area.FILES) "chats stay" in said else "old backup" in said)
        }
    }
}
