package j5i.spatial8d

import j5i.spatial8d.audio.Lyrics
import j5i.spatial8d.data.PlaybackHistoryEntry
import j5i.spatial8d.data.PlaybackStats
import kotlin.test.Test
import kotlin.test.assertEquals

class PlaybackStatsTest {
    @Test fun songTotalsAccumulatesNormalizedSongAndSortsByDuration() {
        val entries = listOf(
            entry("孙燕姿 - 相信.mp3", "孙燕姿", "content://first", 120, 1_000),
            entry("相信.flac", "孙燕姿", "https://cdn.example/second", 180, 2_000),
            entry("晴天.mp3", "周杰伦", "content://third", 240, 3_000),
        )

        val totals = PlaybackStats(entries).songTotals()

        assertEquals(listOf(300, 240), totals.map { it.second })
        assertEquals("相信", Lyrics.displaySongTitle(totals[0].first.name, totals[0].first.artist))
        assertEquals(2_000L, totals[0].first.playedAt)
        assertEquals("晴天", Lyrics.displaySongTitle(totals[1].first.name, totals[1].first.artist))
    }

    private fun entry(name: String, artist: String, uri: String, seconds: Int, playedAt: Long) =
        PlaybackHistoryEntry(
            trackKey = uri,
            name = name,
            artist = artist,
            album = "未知专辑",
            playedAt = playedAt,
            listenedSeconds = seconds,
            source = "local",
            uri = uri,
        )
}
