package j5i.spatial8d

import j5i.spatial8d.audio.AbLoopRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AbLoopRangeTest {
    @Test fun validatesEditableTimeAndTrackBounds() {
        assertEquals(62.125, AbLoopRange.parse("1:02.125"))
        assertEquals(3601.0, AbLoopRange.parse("1:00:01"))
        listOf("NaN", "Infinity", "-1", "1:60", "", "1::2").forEach { assertNull(AbLoopRange.parse(it)) }
        assertTrue(AbLoopRange(1.0, 1.25).validFor(2.0))
        assertFalse(AbLoopRange(1.0, 1.24).validFor(2.0))
        assertFalse(AbLoopRange(1.0, 3.0).validFor(2.0))
        assertFalse(AbLoopRange(Double.NaN, 3.0).validFor(4.0))
    }
}
