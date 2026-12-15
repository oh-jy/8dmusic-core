package j5i.spatial8d

import j5i.spatial8d.audio.Lyrics
import kotlin.test.Test
import kotlin.test.assertEquals

class DisplayTitleTest {
    @Test fun fallsBackToNameWhenArtistUnknown() {
        listOf("未知歌手", "未知艺术家", "佚名", "unknown", "Unknown Artist", "", "   ").forEach { artist ->
            assertEquals("相信", Lyrics.displayTitleWithArtist("相信.mp3", artist))
        }
    }

    @Test fun fallsBackToNameWhenArtistGarbled() {
        // “相信”的 UTF-8 字节被按 Latin-1 解码后的典型乱码，无中日韩字符且含多个增补区字符。
        assertEquals("相信", Lyrics.displayTitleWithArtist("相信.mp3", "ç¸ä¿¡"))
        assertEquals("相信", Lyrics.displayTitleWithArtist("相信.flac", "未知�歌手"))
    }

    @Test fun keepsSingleDiacriticNameAsRealArtist() {
        assertEquals("Björk - 相信", Lyrics.displayTitleWithArtist("相信.mp3", "Björk"))
        assertEquals("Beyoncé - 相信", Lyrics.displayTitleWithArtist("相信.mp3", "Beyoncé"))
    }

    @Test fun combinesKnownArtistAndDedupsPrefix() {
        assertEquals("孙燕姿 - 相信", Lyrics.displayTitleWithArtist("相信.mp3", "孙燕姿"))
        assertEquals("孙燕姿 - 相信", Lyrics.displayTitleWithArtist("孙燕姿 - 相信.mp3", "孙燕姿"))
    }

    @Test fun songTitleRemovesArtistSeparatorsSpacesAndExtension() {
        assertEquals("相信", Lyrics.displaySongTitle("孙燕姿 - 相信.mp3", "孙燕姿"))
        assertEquals("相信", Lyrics.displaySongTitle("孙燕姿-相信.mp3", "孙燕姿"))
        assertEquals("相信", Lyrics.displaySongTitle("孙燕姿 - 相信.mp3", "未知歌手"))
        assertEquals("夜曲", Lyrics.displaySongTitle("夜曲 · 周杰伦", "周杰伦"))
        assertEquals("给我一个理由忘记", Lyrics.displaySongTitle("A-Lin - 给我一个理由忘记.flac", "A-Lin"))
        assertEquals("Let It Be", Lyrics.displaySongTitle("Let It Be.mp3", "The Beatles"))
    }
}
