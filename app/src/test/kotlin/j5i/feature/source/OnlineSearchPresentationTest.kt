package j5i.spatial8d.feature.source

import j5i.spatial8d.data.MusicItem
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnlineSearchPresentationTest {
    @Test fun sameTitleGroupsKeepDistinctSourceVersionsAndSeparateCatalogs() {
        val original = OnlineTrackRow(MusicItem(1, " A   Song ", "first", artist = "First artist"), "platform.netease", "1") {}
        val duplicate = original.copy(item = original.item.copy(uri = "updated"))
        val cover = original.copy(item = MusicItem(2, "a song", "cover", artist = "Cover artist"), sourceId = "platform.qq")
        val remaster = original.copy(item = original.item.copy(id = 3), trackId = "2")
        val live = original.copy(item = original.item.copy(id = 4, name = "A Song (Live)"), trackId = "3")
        val catalog = cover.copy(isCatalog = true, groupable = false)
        val groups = groupOnlineTrackRows(listOf(original, duplicate, cover, live, catalog, remaster))

        assertEquals(listOf(listOf(original, cover, remaster), listOf(live), listOf(catalog)), groups.values.toList())
        assertEquals(groupOnlineTrackRows(listOf(original)).keys.first(), groups.keys.first())
    }

    @Test fun commentPageSortsHotByLikesAndLatestByTimeAndAcceptsOldProviders() {
        val page = parseOnlineCommentPage(JSONObject("""{
            "hot":[{"text":"Second","likes":3,"timeMs":1798600000000},
                {"author":"A","text":"Top","likes":8,"timeMs":1798500000000}],
            "comments":[{"text":"Older","timeMs":1798600000000},{"author":null,"text":" Latest ","likes":-1,
                "timeMs":1798610000000},{"text":"No time"},{"text":null}],"more":true
        }"""))

        assertEquals(listOf(OnlineComment("A", "Top", 8, 1798500000000), OnlineComment("", "Second", 3, 1798600000000)), page.hot)
        assertEquals(listOf(OnlineComment("", "Latest", 0, 1798610000000), OnlineComment("", "Older", 0, 1798600000000),
            OnlineComment("", "No time", 0, 0)), page.latest)
        assertTrue(page.more)
        assertFails {
            parseOnlineCommentPage(JSONObject().put("hot", List(21) { JSONObject().put("text", "Comment") })
                .put("comments", emptyList<Any>()).put("more", false))
        }
    }

    @Test fun playbackCommentsUseTheOriginalSourceAfterResolvingAudioOrMv() {
        val netease = MusicItem(100, "Song", "online://plugin/play?source=platform.netease&id=123", album = "plugin:https:platform.netease")
        val qq = MusicItem(200, "Song", "online://plugin/play?source=platform.qq&id=QQmid", album = "plugin:https:platform.qq")

        assertEquals(OnlineCommentTrack("platform.netease", "123"), playbackCommentTrack(netease, null))
        assertEquals(OnlineCommentTrack("platform.netease", "123"), playbackCommentTrack(netease.copy(uri = "https://example.test/audio"), netease))
        assertEquals(OnlineCommentTrack("platform.qq", "QQmid"), playbackCommentTrack(qq.copy(uri = "file:///mv.mp4", album = "在线缓存:platform.qq"), qq))
        assertNull(playbackCommentTrack(qq.copy(uri = "https://example.test/audio"), netease))
        assertNull(playbackCommentTrack(qq.copy(uri = "file:///song.mp3", album = "Local"), qq))
        assertNull(onlineCommentTrack("online://provider/play?source=platform.qq&id=QQmid"))
        assertNull(onlineCommentTrack("online://plugin/play?source=platform.qq&id=QQ%26mid"))
    }

    @Test fun localCommentMatchingRequiresTheNameAndAnyEnteredArtists() {
        fun track(id: String, title: String, artist: String) = JSONObject().put("id", id).put("title", title).put("artist", artist)
        val original = track("100", " Same　Song ", "歌手甲 / 歌手乙")
        val cover = track("200", "Same Song", "歌手丙")
        val live = track("300", "Same Song (Live)", "歌手甲")
        val playlist = track("400", "Same Song", "歌手甲").put("playlist", true)
        val rows = listOf(original, cover, live, playlist, original)
        fun matches(title: String, artist: String) = matchCommentTracks("platform.netease", rows, title, artist).map { it.track.id }

        assertEquals(listOf("100"), matches("same song", "歌手乙"))
        assertEquals(listOf("100"), matches("same song", "歌手乙、歌手甲"))
        assertEquals(listOf("200"), matches("same song", "歌手丙"))
        assertEquals(listOf("100", "200"), matches("same song", ""))
        assertEquals(listOf("300"), matches("same song (live)", "歌手甲"))
        assertEquals(emptyList(), matches("same song", "歌手乙、歌手丙"))
        assertEquals(emptyList(), matchCommentTracks("platform.kugou", rows, "same song", ""))
    }

    @Test fun localCommentDefaultsPreferTaggedArtistAndPreserveTheSongName() {
        val track = MusicItem(100, "A - Alive - Live.mp3", "file:///song.mp3", artist = "A")
        assertEquals("Alive - Live" to "A", commentMatchDefaults(track))
        assertEquals("Alive" to "A", commentMatchDefaults(track.copy(name = "Alive.mp3")))
        assertEquals("Alive - Live" to "A", commentMatchDefaults(track.copy(artist = "未知歌手")))
        assertEquals("Alive - Live" to "A", commentMatchDefaults(track.copy(name = "Alive - Live.mp3")))
    }

    @Test fun automaticCommentsPreferExactArtistsAndDoNotGuessBetweenUnknownArtists() {
        val duet = CommentTrackMatch(OnlineCommentTrack("platform.netease", "1"), "Song", "A / B", "")
        val solo = CommentTrackMatch(OnlineCommentTrack("platform.qq", "MID"), "Song", "A", "")
        val otherSource = solo.copy(track = OnlineCommentTrack("platform.netease", "2"))
        val cover = duet.copy(artist = "C")

        assertEquals(solo, defaultCommentMatch(groupCommentTracks(listOf(duet, solo)), "A")?.match)
        assertEquals(duet, defaultCommentMatch(groupCommentTracks(listOf(duet)), "A")?.match)
        assertEquals(solo, defaultCommentMatch(groupCommentTracks(listOf(solo, otherSource)), "")?.match)
        assertNull(defaultCommentMatch(groupCommentTracks(listOf(solo, cover)), ""))
        assertNull(defaultCommentMatch(emptyList(), "A"))
    }

    @Test fun commentsGroupAcrossAlbumsOnlyForTheSameTitleAndCompleteArtistsOnOnePlatform() {
        val single = CommentTrackMatch(OnlineCommentTrack("platform.netease", "1"), "Song", "A / B", "Single")
        val album = single.copy(track = single.track.copy(id = "2"), title = " SONG ", artist = "b、a", album = "Album")
        val solo = single.copy(track = single.track.copy(id = "3"), artist = "A")
        val live = single.copy(track = single.track.copy(id = "4"), title = "Song (Live)")
        val unknown = single.copy(track = single.track.copy(id = "5"), artist = "未知歌手")
        val untagged = unknown.copy(track = unknown.track.copy(id = "6"), artist = "")
        val otherSource = single.copy(track = OnlineCommentTrack("platform.qq", "MID"))
        val tracks = listOf(single, album, single, solo, live, unknown, untagged, otherSource)
        val groups = groupCommentTracks(tracks)

        assertEquals(listOf(listOf(single.track, album.track), listOf(solo.track), listOf(live.track),
            listOf(unknown.track), listOf(untagged.track), listOf(otherSource.track)), groups.map { it.tracks })
        assertEquals(groups.first(), defaultCommentMatch(groups, "B / A"))
    }

    @Test fun mergedCommentsUseTheSelectedSortAndDeduplicateOnlyIdentifiableCopies() {
        val original = OnlineComment("A", "One", 10, 1000)
        val duplicate = original.copy(likes = 11)
        val latest = OnlineComment("B", "Two", 1, 3000)
        val timeless = OnlineComment("A", "One", 1, 0)
        val anonymous = OnlineComment("", "One", 0, 1000)
        val combined = listOf(original, latest, duplicate, timeless, timeless, anonymous, anonymous)

        assertEquals(listOf(latest, duplicate, anonymous, anonymous, timeless, timeless), mergeOnlineComments(combined, hot = false))
        assertEquals(listOf(duplicate, latest, timeless, timeless, anonymous, anonymous), mergeOnlineComments(combined, hot = true))
    }
}
