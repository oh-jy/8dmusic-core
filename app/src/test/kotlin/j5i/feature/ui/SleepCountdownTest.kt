package j5i.spatial8d.feature.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class SleepCountdownTest {
    @Test fun roundsUpPartialSecondsAndNeverDisplaysNegativeTime() {
        val deadline = 901_000L
        assertEquals(900L, sleepCountdownSeconds(deadline, 1000L))
        assertEquals(900L, sleepCountdownSeconds(deadline, 1999L))
        assertEquals(899L, sleepCountdownSeconds(deadline, 2000L))
        assertEquals(1L, sleepCountdownSeconds(deadline, deadline - 1L))
        assertEquals(0L, sleepCountdownSeconds(deadline, deadline))
        assertEquals(0L, sleepCountdownSeconds(deadline, deadline + 1000L))
    }
}
