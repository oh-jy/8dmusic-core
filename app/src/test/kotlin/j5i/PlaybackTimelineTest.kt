package j5i.spatial8d

import j5i.spatial8d.audio.PlaybackTimeline
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class PlaybackTimelineTest {
    @Test fun servicePublishesReloadTimelineBeforeResettingPlayer() {
        val source = File("src/main/kotlin/j5i/audio/PlaybackService.kt").readText()
        val load = source.substringAfter("fun load(item:").substringBefore("fun seekRadioReplay")
        check(load.indexOf("timeline.begin(") in 0 until load.indexOf("player.stop()")) {
            "load must publish its requested position before stop resets the decoder timeline"
        }
        check("val playbackPosition: Double get() = timeline.position(player.position)" in source)
        check("val playbackDuration: Double get() = timeline.duration(player.duration)" in source)
    }

    @Test fun seekReloadKeepsTargetAndDurationUntilPrepared() {
        val timeline = PlaybackTimeline()
        timeline.begin(90.0, 240.0)
        assertEquals(90.0, timeline.position(0.0))
        assertEquals(240.0, timeline.duration(0.0))
        timeline.begin(30.0, timeline.duration(0.0))
        assertEquals(30.0, timeline.position(0.0))
        timeline.finish()
        assertEquals(30.1, timeline.position(30.1))
        assertEquals(240.0, timeline.duration(240.0))
        timeline.begin(0.0, 180.0)
        assertEquals(0.0, timeline.position(30.1))
        assertEquals(180.0, timeline.duration(0.0))
        timeline.finish()
        assertEquals(0.0, timeline.position(0.0))
    }
}
