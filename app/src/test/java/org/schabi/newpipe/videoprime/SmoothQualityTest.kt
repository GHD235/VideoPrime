package org.schabi.newpipe.videoprime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmoothQualityTest {
    @Test
    fun resolutionsAreNamedAsOnYouTube() {
        assertEquals(1080, SmoothQuality.lines(1920, 1080))
        assertEquals(1080, SmoothQuality.lines(1920, 804)) // film
        assertEquals(1080, SmoothQuality.lines(1080, 1920)) // portrait
        assertEquals(1080, SmoothQuality.lines(1440, 1080)) // 4:3
        assertEquals(480, SmoothQuality.lines(854, 480))
        assertEquals(240, SmoothQuality.lines(426, 240))
        assertEquals(720, SmoothQuality.lines(-1, 720))
    }

    @Test
    fun choiceFallsToTheNearestBelow() {
        val labels = listOf("1440p60", "1080p60", "720p", "480p")
        assertEquals(1, SmoothQuality.closest(labels, "1080p60"))
        assertEquals(1, SmoothQuality.closest(labels, "1080p"))
        assertEquals(0, SmoothQuality.closest(labels, "2160p60"))
        assertEquals(3, SmoothQuality.closest(labels, "144p"))
        assertNull(SmoothQuality.closest(emptyList(), "1080p"))
    }
}
