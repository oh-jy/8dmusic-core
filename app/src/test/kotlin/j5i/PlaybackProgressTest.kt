package j5i.spatial8d.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaybackProgressTest {
    @Test fun pixelCatCyclesThroughFourPoses() {
        val frames = (0..3).map { PlaybackProgressDrawable.catFrame((it + .5f) / 12f) }
        assertEquals(4, frames.distinct().size)
        assertTrue(frames.all { frame -> frame.size == 9 && frame.all { it.length == 20 } })
        assertEquals(frames.first(), PlaybackProgressDrawable.catFrame(4.5f / 12f))
    }

    @Test fun styleKeysRoundTripAndUnknownValuesUseComet() {
        assertEquals(10, PlaybackProgressStyle.entries.size)
        assertEquals(10, PlaybackProgressStyle.entries.map { it.key }.distinct().size)
        PlaybackProgressStyle.entries.forEach { style ->
            assertEquals(style, PlaybackProgressStyle.fromKey(style.key))
        }
        listOf(null, "", "old_style").forEach { key ->
            assertEquals(PlaybackProgressStyle.COMET, PlaybackProgressStyle.fromKey(key))
        }
    }

    @Test fun markersStayInsideTrackAtEndpointsAndOnNarrowTracks() {
        assertEquals(14f, PlaybackProgressDrawable.markerCenter(100f, 0f))
        assertEquals(50f, PlaybackProgressDrawable.markerCenter(100f, .5f))
        assertEquals(86f, PlaybackProgressDrawable.markerCenter(100f, 1f))
        assertEquals(14f, PlaybackProgressDrawable.markerCenter(100f, -1f))
        assertEquals(86f, PlaybackProgressDrawable.markerCenter(100f, 2f))
        for (width in listOf(0f, 1f, 10f, 28f, 100f)) {
            for (fraction in listOf(0f, .25f, .5f, .75f, 1f)) {
                val center = PlaybackProgressDrawable.markerCenter(width, fraction)
                assertTrue(center in 0f..width)
            }
        }
        assertEquals(5f, PlaybackProgressDrawable.markerCenter(10f, 0f))
        assertEquals(5f, PlaybackProgressDrawable.markerCenter(10f, 1f))
        assertEquals(0f, PlaybackProgressDrawable.markerCenter(-1f, .5f))
    }

    @Test fun progressSmoothingConvergesWithoutOvershootInBothDirections() {
        for (target in listOf(.48f, .52f)) {
            var current = .5f
            repeat(12) {
                val next = PlaybackProgressDrawable.smoothFraction(current, target, 16L)
                assertTrue(next in minOf(current, target)..maxOf(current, target))
                current = next
            }
            assertEquals(target, current, .0011f)
        }
        val singleFrame = PlaybackProgressDrawable.smoothFraction(.5f, .52f, 32L)
        val halfFrame = PlaybackProgressDrawable.smoothFraction(.5f, .52f, 16L)
        assertEquals(singleFrame, PlaybackProgressDrawable.smoothFraction(halfFrame, .52f, 16L), .00001f)
        assertEquals(.5f, PlaybackProgressDrawable.smoothFraction(.5f, .52f, 0L))
        assertEquals(.5f, PlaybackProgressDrawable.smoothFraction(.5f, .52f, -1L))
        assertEquals(.9f, PlaybackProgressDrawable.smoothFraction(.5f, .9f, 16L))
        assertEquals(.52f, PlaybackProgressDrawable.smoothFraction(.5f, .52f, 1000L))
    }
}
