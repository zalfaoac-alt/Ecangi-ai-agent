package org.ecangi.agent.iaaa.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeToolTest {
    @Test fun youtubeLinksAreRecognised() {
        val w = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
        assertEquals(w, YoutubeTool.canonical("https://youtu.be/dQw4w9WgXcQ?si=abc"))
        assertEquals(w, YoutubeTool.canonical("https://m.youtube.com/watch?feature=share&v=dQw4w9WgXcQ"))
        assertEquals(w, YoutubeTool.canonical("https://youtube.com/shorts/dQw4w9WgXcQ"))
        assertNull(YoutubeTool.canonical("https://example.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test fun requestCarriesTheVideoAndTheQuestion() {
        val r = YoutubeTool.request("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "ما الفكرة الأساسية؟")
        assertTrue(r.contains("file_uri")); assertTrue(r.contains("ما الفكرة"))
    }
}
