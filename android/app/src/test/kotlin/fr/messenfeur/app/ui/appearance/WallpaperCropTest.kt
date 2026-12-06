package fr.messenfeur.app.ui.appearance

import org.junit.Assert.assertEquals
import org.junit.Test

class WallpaperCropTest {

    @Test
    fun aLargerPictureStaysOverTheFrame() {
        // Frame from 100 to 400; a picture 600 wide may start between -200 and 100.
        assertEquals(100f, keepCovering(150f, 100f, 400f, 600f))
        assertEquals(-200f, keepCovering(-500f, 100f, 400f, 600f))
        assertEquals(-50f, keepCovering(-50f, 100f, 400f, 600f))
    }

    @Test
    fun aPictureAFractionSmallerThanTheFrameIsCentred() {
        // Rounding at the smallest zoom: the range would be empty and coerceIn would throw.
        val extent = 300f - 0.0001f
        assertEquals(100.00005f, keepCovering(42f, 100f, 400f, extent), 0.0001f)
    }
}
