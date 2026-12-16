package j5i.spatial8d.audio

import kotlin.test.Test
import kotlin.test.assertEquals

class MediaMetadataTextTest {
    @Test fun removesArtistPrefixFromSystemTitle() {
        assertEquals("坏天气", MediaMetadataText.title("孙燕姿 -坏天气", "孙燕姿"))
        assertEquals("坏天气", MediaMetadataText.title("孙燕姿 - 坏天气.mp3", "孙燕姿"))
        assertEquals("Let It Be", MediaMetadataText.title("The Beatles - Let It Be.mp3", "The Beatles"))
    }

    @Test fun unknownArtistIsBlankForSystemControls() {
        listOf("未知歌手", "未知艺术家", "unknown", "Unknown Artist", "", "  ").forEach { artist ->
            assertEquals("", MediaMetadataText.artist(artist))
            assertEquals("坏天气", MediaMetadataText.title("坏天气.mp3", artist))
        }
    }
}
