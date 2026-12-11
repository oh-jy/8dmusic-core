package j5i.spatial8d
import j5i.spatial8d.feature.ui.*
import j5i.spatial8d.feature.playback.*
import j5i.spatial8d.feature.source.*
import j5i.spatial8d.feature.video.*
import j5i.spatial8d.feature.update.*
import j5i.spatial8d.feature.cache.*

import j5i.spatial8d.provider.audioCacheId
import j5i.spatial8d.provider.providerAudioFileFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaybackCacheTest {
    @Test fun identifiesOnlyProviderAudioCacheFiles() {
        assertEquals(123L, audioCacheId("123.m4a"))
        assertEquals(-42L, audioCacheId("-42.m4a"))
        assertEquals(123L, audioCacheId("123.flac"))
        assertEquals(-42L, audioCacheId("-42.mp3"))
        assertEquals(123L, audioCacheId("123.ogg"))
        assertNull(audioCacheId("123.part"))
        assertNull(audioCacheId("favorite.m4a"))
    }

    @Test fun keepsDownloadedAudioFormat() {
        assertEquals("flac" to "audio/flac", providerAudioFileFormat("audio/flac"))
        assertEquals("mp3" to "audio/mpeg", providerAudioFileFormat("audio/mpeg"))
        assertEquals("ogg" to "audio/ogg", providerAudioFileFormat("audio/vorbis"))
        assertEquals("m4a" to "audio/mp4", providerAudioFileFormat("audio/mp4a-latm"))
    }

    @Test fun onlyUnhidesPlayableKuwoPlugin() {
        kotlin.test.assertFalse(onlinePluginIsPlayable("platform.kuwo", listOf("search")))
        kotlin.test.assertTrue(onlinePluginIsPlayable("platform.kuwo", listOf("search", "resolve")))
        kotlin.test.assertTrue(onlinePluginIsPlayable("platform.netease", listOf("resolve")))
        kotlin.test.assertTrue(onlinePluginIsPlayable("platform.fivesing", listOf("resolve")))
        kotlin.test.assertFalse(onlinePluginIsPlayable("platform.migu", listOf("search")))
    }
}
