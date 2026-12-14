package j5i.spatial8d

import j5i.spatial8d.feature.ui.ArtistImageCandidate
import j5i.spatial8d.feature.ui.collectArtistImages
import j5i.spatial8d.feature.ui.parseDeezerArtistImages
import j5i.spatial8d.feature.ui.parseKugouArtistImages
import j5i.spatial8d.feature.ui.parseNeteaseArtistImages
import j5i.spatial8d.feature.ui.parseQqArtistImages
import j5i.spatial8d.feature.ui.parseQqSmartboxArtistImages
import j5i.spatial8d.feature.ui.rankArtistImages
import org.json.JSONArray
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ArtistImageSearchTest {
    @Test fun parsesQqAndKugouSingerResponsesWithoutSubstitutingAlbumArt() {
        val qq = parseQqArtistImages(JSONArray("""[
            {"singerMID":"0025NhlN2yWrP4","singerName":"周杰伦","singerPic":"http://y.gtimg.cn/music/photo_new/T001R150x150M0000025NhlN2yWrP4_11.jpg"},
            {"mid":"abc123","name":"Jay Chou"},
            {"albummid":"album","albumname":"Album"},null,
            {"mid":"../invalid","name":"Invalid","singerPic":"javascript:invalid"}
        ]"""))
        val kugou = parseKugouArtistImages(JSONArray("""[
            {"singername":"周杰伦","singerid":3520,"imgurl":"http://singerimg.kugou.com/uploadpic/softhead/{size}/20260324/20260324203006202058.jpg"},
            {"singername":"No portrait","AlbumImage":"https://example.com/album.jpg"},null
        ]"""))
        assertEquals(2, qq.size)
        assertEquals("https://y.gtimg.cn/music/photo_new/T001R500x500M0000025NhlN2yWrP4_11.jpg", qq.first().imageUrl)
        assertEquals("https://y.gtimg.cn/music/photo_new/T001R500x500M000abc123.jpg", qq.last().imageUrl)
        assertEquals("https://singerimg.kugou.com/uploadpic/softhead/400/20260324/20260324203006202058.jpg", kugou.single().imageUrl)
        assertEquals("酷狗", kugou.single().source)
    }

    @Test fun retainsNeteaseAndDeezerAndRejectsBlankNamesAndDuplicateImages() {
        val netease = parseNeteaseArtistImages(JSONArray("""[
            {"name":"周杰伦","picUrl":"https://p1.music.126.net/NWv6PtSBkyWZzqbJVzBr7g==/109951169164936450.jpg"},
            {"name":"周杰伦.","img1v1Url":"http://example.com/portrait.jpg?size=300"},
            {"name":"","picUrl":"https://example.com/blank.jpg"},
            {"name":"其他歌手","picUrl":"https://example.com/other.jpg"}
        ]"""))
        val deezer = parseDeezerArtistImages(JSONArray("""[
            {"name":"Jay Chou","picture_xl":"https://example.com/xl.jpg","picture_big":"https://example.com/big.jpg"},
            {"name":"Jay Chou","picture_xl":"invalid","picture_big":"https://example.com/fallback.jpg"}
        ]"""))
        assertTrue(netease.first().imageUrl.endsWith("?param=600y600"))
        assertTrue(netease[1].imageUrl.endsWith("?size=300"))
        assertEquals("https://example.com/xl.jpg", deezer.first().imageUrl)
        assertEquals("https://example.com/fallback.jpg", deezer.last().imageUrl)
        assertEquals(2, rankArtistImages(netease + netease + deezer, "周杰伦").size)
        assertEquals(2, rankArtistImages(deezer, "  JAY CHOU  ").size)
        assertTrue(rankArtistImages(netease, "!!!").isEmpty())
        assertTrue(rankArtistImages(netease, "").isEmpty())
    }

    @Test fun parsesQqSmartboxSingerFallback() {
        val rows = parseQqSmartboxArtistImages(JSONArray("""[
            {"mid":"001pWERg3vFgg8","name":"孙燕姿","pic":"http://y.gtimg.cn/music/photo_new/T001R150x150M000001pWERg3vFgg8_6.jpg"},
            {"mid":"abc123","name":"Jay Chou"},
            {"mid":"../invalid","name":"Invalid","pic":"javascript:invalid"}
        ]"""))
        assertEquals(2, rows.size)
        assertEquals("https://y.gtimg.cn/music/photo_new/T001R500x500M000001pWERg3vFgg8_6.jpg", rows.first().imageUrl)
        assertEquals("https://y.gtimg.cn/music/photo_new/T001R500x500M000abc123.jpg", rows.last().imageUrl)
    }

    @Test fun publishesFastProviderBeforeSlowProviderCompletesAndKeepsSourceOrder() {
        val releaseSlow = CountDownLatch(1)
        val progress = mutableListOf<List<ArtistImageCandidate>>()
        val slow = ArtistImageCandidate("Jay Chou", "slow", "https://example.com/slow.jpg")
        val fast = ArtistImageCandidate("Jay Chou", "fast", "https://example.com/fast.jpg")
        val result = collectArtistImages("Jay Chou", linkedMapOf(
            "slow" to { check(releaseSlow.await(2, TimeUnit.SECONDS)); listOf(slow) },
            "fast" to { listOf(fast) },
            "failed" to { error("fixture failure") }
        ), timeoutMillis = 3_000, onProgress = { rows, _ ->
            progress += rows
            if (fast in rows) releaseSlow.countDown()
        })
        assertEquals(listOf(fast), progress.first { it.isNotEmpty() })
        assertEquals(listOf(slow, fast), result.first)
        assertTrue(result.second.contains("failed 失败"))
    }

    @Test fun totalDeadlineKeepsPartialResultsAndInterruptsUnfinishedProvider() {
        val stopped = CountDownLatch(1)
        val never = CountDownLatch(1)
        val fast = ArtistImageCandidate("Jay Chou", "fast", "https://example.com/fast.jpg")
        val started = System.nanoTime()
        val result = collectArtistImages("Jay Chou", linkedMapOf(
            "slow" to {
                try { never.await(); emptyList<ArtistImageCandidate>() } finally { stopped.countDown() }
            },
            "fast" to { listOf(fast) }
        ), timeoutMillis = 250)
        assertEquals(listOf(fast), result.first)
        assertTrue(result.second.contains("slow 超时"))
        assertTrue(stopped.await(1, TimeUnit.SECONDS))
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 2_000)
    }

    @Test fun interruptingSearchCancelsItsWorkers() {
        val started = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val interrupted = AtomicBoolean(false)
        val thread = Thread {
            try {
                collectArtistImages("Jay Chou", mapOf("blocked" to {
                    started.countDown()
                    try { CountDownLatch(1).await(); emptyList<ArtistImageCandidate>() }
                    finally { stopped.countDown() }
                }))
            } catch (_: InterruptedException) { interrupted.set(true) }
        }
        thread.start()
        try {
            assertTrue(started.await(1, TimeUnit.SECONDS))
            thread.interrupt()
            thread.join(1_000)
            assertTrue(interrupted.get())
            assertTrue(stopped.await(1, TimeUnit.SECONDS))
            assertTrue(!thread.isAlive)
        } finally { thread.interrupt() }
    }
}
