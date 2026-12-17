package j5i.spatial8d.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LyricsFocusTest {
    @Test fun animationUsesPlaybackPositionAndSupportsSeeking() {
        assertEquals(LyricEffectTiming(0, 2000), lyricEffectTiming(1000, 3000, 500, 0))
        assertEquals(LyricEffectTiming(500, 2000), lyricEffectTiming(1000, 3000, 1500, 0))
        assertEquals(LyricEffectTiming(100, 2000), lyricEffectTiming(1000, 3000, 1100, 0))
    }

    @Test fun styleChangeRestartsAnimationWithinTheCurrentLine() {
        assertEquals(LyricEffectTiming(0, 1000), lyricEffectTiming(1000, 3000, 2000, 2000))
        assertEquals(LyricEffectTiming(250, 1000), lyricEffectTiming(1000, 3000, 2250, 2000))
    }

    @Test fun finalLineAndInvalidEndRemainVisible() {
        assertEquals(LyricEffectTiming(1000, 5000), lyricEffectTiming(1000, null, 2000, 0))
        val finalLine = lyricEffectTiming(1000, null, 12000, 0)
        assertTrue(finalLine.durationMs - finalLine.elapsedMs >= 1000)
        assertEquals(LyricEffectTiming(1000, 5000), lyricEffectTiming(1000, 1000, 2000, 0))
    }

    @Test fun lineModesShowCurrentNeighborsOrAllRows() {
        val indices = (0..6).toList()
        assertEquals(listOf(3), indices.filter { lyricRowVisible(it, 3, 1) })
        assertEquals(listOf(2, 3, 4), indices.filter { lyricRowVisible(it, 3, 3) })
        assertEquals(indices, indices.filter { lyricRowVisible(it, 3, 0) })
        assertEquals(listOf(0, 1), indices.filter { lyricRowVisible(it, -1, 3) })
        assertEquals(listOf(5, 6), indices.filter { lyricRowVisible(it, 6, 3) })
    }

    @Test fun visualizationDefaultsToThreeLinesAndMigratesAllLines() {
        assertEquals(3, VisualCreative().lyricLines)
        assertEquals(3, VisualCreative.decode(VisualCreative(lyricLines = 0).encode()).lyricLines)
        listOf(1, 3).forEach { mode ->
            assertEquals(mode, VisualCreative.decode(VisualCreative(lyricLines = mode).encode()).lyricLines)
        }
    }

    @Test fun lyricBackgroundSettingsRoundTrip() {
        val original = VisualCreative(lyricBackgroundAlpha = 40, lyricBackgroundBlur = 8)
        val decoded = VisualCreative.decode(original.encode())
        assertEquals(40, decoded.lyricBackgroundAlpha)
        assertEquals(8, decoded.lyricBackgroundBlur)
    }

    @Test fun lyricBackgroundMayBeFullyTransparent() {
        val original = VisualCreative(lyricBackgroundAlpha = 0, lyricBackgroundBlur = 28)
        val decoded = VisualCreative.decode(original.encode())
        assertEquals(0, decoded.lyricBackgroundAlpha)
        assertEquals(7, LyricsImageTransition.entries.size)
        repeat(30) { check(nextLyricsImageTransition() in LyricsImageTransition.entries) }
    }
}
