package j5i.spatial8d.feature.ui

import j5i.spatial8d.data.MusicItem
import kotlin.test.Test
import kotlin.test.assertEquals

class DualTrackFilterTest {
    @Test fun matchesTitleArtistAndAlbumWithoutLosingTrackIdentityOrOrder() {
        val first = MusicItem(1, "同名曲", "first", artist = "Artist A", album = "Live Album")
        val second = MusicItem(2, "同名曲", "second", artist = "Artist B", album = "Studio")
        val tracks = listOf(first, second)

        assertEquals(tracks, filterDualTracks(tracks, "　 "))
        assertEquals(tracks, filterDualTracks(tracks, "同名"))
        assertEquals(listOf(first), filterDualTracks(tracks, "同名　live"))
        assertEquals(listOf(second), filterDualTracks(tracks, "studio ARTIST"))
        assertEquals(emptyList(), filterDualTracks(tracks, "missing"))
    }
}
