package j5i.spatial8d
import j5i.spatial8d.feature.ui.*
import j5i.spatial8d.feature.playback.*
import j5i.spatial8d.feature.source.*
import j5i.spatial8d.feature.video.*
import j5i.spatial8d.feature.update.*
import j5i.spatial8d.feature.cache.*

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.data.estimatedKbps

class AudioDetailsTest {
    @Test fun estimatesAverageLocalBitrateWithoutFakingOnlineValues() {
        val local = MusicItem(1, "song.mp3", "content://media/1", size = 2_400_000, duration = 100_000)
        val online = local.copy(uri = "https://example.test/song.mp3")
        assertEquals("~192 kbps", local.estimatedKbps())
        assertNull(online.estimatedKbps())
        assertNull(local.copy(size = 0).estimatedKbps())
    }

    @Test fun formatsOnlyKnownValues() {
        assertEquals("AAC · 44100 Hz · 192 kbps", audioDetails("audio/mp4a-latm", 44100, 192000))
        assertEquals("FLAC · 48000 Hz", audioDetails("audio/flac", 48000, 0))
        assertEquals("", audioDetails("", 0, 0))
    }

    @Test fun appendsAvailableInfoToExistingStatus() {
        assertEquals("正在播放 · AAC · 44100 Hz · 专辑", playbackStatusWithInfo("正在播放", "AAC · 44100 Hz", "专辑"))
        assertEquals("当前歌词", playbackStatusWithInfo("当前歌词", "", ""))
    }
}
