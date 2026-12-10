package j5i.spatial8d.feature.transfer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFailsWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class TransferSyncTest {
    private fun meta(name: String, size: Long, hash: String = "$name:$size") = SyncMeta(name, size, "audio/mpeg", hash)

    @Test fun disjointLibrariesExchangeEverything() {
        val local = listOf(meta("a.mp3", 100), meta("b.mp3", 200))
        val remote = listOf(meta("c.mp3", 300))
        val diff = diffSyncSongs(local, remote)
        assertEquals(listOf("a.mp3", "b.mp3"), diff.push.map { it.name })
        assertEquals(listOf("c.mp3"), diff.pull.map { it.name })
    }

    @Test fun identicalLibrariesNeedNoTransfer() {
        val songs = listOf(meta("a.mp3", 100), meta("b.mp3", 200))
        val diff = diffSyncSongs(songs, songs)
        assertEquals(0, diff.push.size)
        assertEquals(0, diff.pull.size)
    }

    @Test fun partialOverlapOnlySyncsMissingSongs() {
        val local = listOf(meta("shared.mp3", 100), meta("only-local.mp3", 200))
        val remote = listOf(meta("shared.mp3", 100), meta("only-remote.mp3", 300))
        val diff = diffSyncSongs(local, remote)
        assertEquals(listOf("only-local.mp3"), diff.push.map { it.name })
        assertEquals(listOf("only-remote.mp3"), diff.pull.map { it.name })
    }

    @Test fun sameNameWithDifferentSizeFlowsBothWays() {
        val local = listOf(meta("song.mp3", 100))
        val remote = listOf(meta("song.mp3", 200))
        val diff = diffSyncSongs(local, remote)
        assertEquals(listOf("song.mp3"), diff.push.map { it.name })
        assertEquals(listOf("song.mp3"), diff.pull.map { it.name })
    }

    @Test fun duplicatesByKeyAreSkippedTogether() {
        val local = listOf(meta("a.mp3", 100), meta("a.mp3", 100), meta("b.mp3", 200))
        val remote = listOf(meta("a.mp3", 100))
        val diff = diffSyncSongs(local, remote)
        assertEquals(listOf("b.mp3"), diff.push.map { it.name })
        assertEquals(0, diff.pull.size)
    }

    @Test fun renamedCopiesAndSameNameSameSizeDifferentContentsUseHashes() {
        val local = listOf(meta("original.mp3", 100, "shared"), meta("song.mp3", 200, "local"))
        val remote = listOf(meta("renamed.mp3", 100, "shared"), meta("song.mp3", 200, "remote"))
        val diff = diffSyncSongs(local, remote)
        assertEquals(listOf("local"), diff.push.map { it.key })
        assertEquals(listOf("remote"), diff.pull.map { it.key })
        val union = local + diff.pull
        assertEquals(SyncDiff(emptyList(), emptyList()), diffSyncSongs(union, remote + diff.push))
    }

    @Test fun emptyDeviceCanReceiveAndMissingDuplicatesTransferOnlyOnce() {
        val songs = listOf(meta("a.mp3", 100), meta("a-copy.mp3", 100, "a.mp3:100"))
        assertEquals(1, diffSyncSongs(emptyList(), songs).pull.size)
        assertEquals(1, diffSyncSongs(songs, emptyList()).push.size)
        assertEquals(SyncDiff(emptyList(), emptyList()), diffSyncSongs(emptyList(), emptyList()))
    }

    @Test fun verifiesBytesAndRejectsTruncationOrSameLengthCorruption() {
        val bytes = "abc".toByteArray()
        val fingerprint = fingerprintSync(ByteArrayInputStream(bytes))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", fingerprint.first)
        assertEquals(3L, fingerprint.second)
        val output = ByteArrayOutputStream()
        copyVerifiedSync(ByteArrayInputStream(bytes), output, fingerprint.first, 3)
        assertEquals("abc", output.toString("UTF-8"))
        assertFailsWith<IOException> {
            copyVerifiedSync(ByteArrayInputStream("ab".toByteArray()), ByteArrayOutputStream(), fingerprint.first, 3)
        }
        assertFailsWith<IOException> {
            copyVerifiedSync(ByteArrayInputStream("abd".toByteArray()), ByteArrayOutputStream(), fingerprint.first, 3)
        }
    }

    @Test fun normalizesSyncAddressesToRoot() {
        assertEquals("http://192.168.0.112:17831", normalizeSyncUrl("192.168.0.112"))
        assertEquals("http://192.168.0.112:17831", normalizeSyncUrl("http://192.168.0.112:17831/songs"))
        assertEquals("http://192.168.0.112:18000", normalizeSyncUrl("192.168.0.112:18000"))
        assertEquals("https://example.test:17831", normalizeSyncUrl("https://example.test/songs/file/2"))
        assertNull(normalizeSyncUrl(""))
        assertNull(normalizeSyncUrl("http://"))
    }
}
