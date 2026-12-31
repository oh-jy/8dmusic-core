package j5i.spatial8d.feature.source

import j5i.spatial8d.ui.DanmakuSettings
import j5i.spatial8d.ui.VisualCreative
import j5i.spatial8d.ui.danmakuLaneAvailable
import j5i.spatial8d.ui.danmakuRowCount
import org.json.JSONObject
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CommentDanmakuTest {
    @Test fun settingsRoundTripAndOldRecipesKeepTheirDefaults() {
        val settings = DanmakuSettings(true, "platform.qq", 2, 150, 75, 2, 8)
        val recipe = VisualCreative(danmaku = settings)
        assertEquals(recipe, VisualCreative.decode(recipe.encode()))
        val old = JSONObject(recipe.encode()).apply { remove("danmaku") }
        assertEquals(DanmakuSettings(), VisualCreative.decode(old.toString()).danmaku)
        assertEquals(75, DanmakuSettings().fontSize)
        assertEquals(75, DanmakuSettings.decode(JSONObject().put("fontSize", 100)).fontSize)
        assertEquals(100, DanmakuSettings.decode(DanmakuSettings(fontSize = 100).encode()).fontSize)
        val bounded = DanmakuSettings.decode(JSONObject().put("minRows", 12).put("maxRows", 1)
            .put("preferredSource", "other").put("fontSize", 1000).put("density", -1).put("position", -1))
        assertEquals(DanmakuSettings(false, "platform.netease", 0, 200, 25, 12, 12), bounded)
    }

    @Test fun preferredSourceIsUsedWithoutLoadingTheBackupWhenItHasComments() {
        val calls = mutableListOf<String>()
        val pool = CommentPool("platform.qq", listOf(OnlineComment("A", "Comment", 1, 100)))
        assertEquals(pool, loadPreferredCommentPool("platform.qq") { source -> calls += source; pool })
        assertEquals(listOf("platform.qq"), calls)
        assertEquals(listOf("platform.netease", "platform.qq"), preferredCommentSources("other"))
    }

    @Test fun missingEmptyAndFailedPreferredSourcesAllFallBack() {
        val backup = CommentPool("platform.qq", listOf(OnlineComment("A", "Comment", 1, 100)))
        for (behavior in listOf("missing", "empty", "failed")) {
            val calls = mutableListOf<String>()
            val result = loadPreferredCommentPool("platform.netease") { source ->
                calls += source
                if (source == "platform.qq") backup else when (behavior) {
                    "empty" -> CommentPool(source, emptyList())
                    "failed" -> error("Network error")
                    else -> null
                }
            }
            assertEquals(backup, result)
            assertEquals(listOf("platform.netease", "platform.qq"), calls)
        }
        assertNull(loadPreferredCommentPool("platform.qq") { null })
        assertFailsWith<IllegalStateException> { loadPreferredCommentPool("platform.qq") { error("Network error") } }
        var calls = 0
        assertFailsWith<InterruptedException> {
            loadPreferredCommentPool("platform.qq") { calls++; throw InterruptedException() }
        }
        assertEquals(1, calls)
    }

    @Test fun randomRowsStayWithinConfiguredAndVisibleBounds() {
        val settings = DanmakuSettings()
        val random = Random(12)
        assertEquals((3..10).toSet(), (1..1000).map { danmakuRowCount(settings, 200f, 20f, random) }.toSet())
        assertEquals(setOf(1), (1..100).map { danmakuRowCount(settings, 25f, 20f, random) }.toSet())
        assertEquals(setOf(4), (1..100).map { danmakuRowCount(settings.copy(minRows = 4, maxRows = 4), 500f, 20f, random) }.toSet())
    }

    @Test fun laneChecksPreventEntryOverlapAndFasterCommentsCatchingUp() {
        assertFalse(danmakuLaneAvailable(250f, 100f, 50f, 40f, 360f, 24f))
        assertTrue(danmakuLaneAvailable(200f, 100f, 50f, 40f, 360f, 24f))
        assertFalse(danmakuLaneAvailable(200f, 100f, 40f, 80f, 360f, 24f))
        assertTrue(danmakuLaneAvailable(-50f, 100f, 40f, 80f, 360f, 24f))
    }

    @Test fun batchesKeepOverflowAndResumeAtTheNextPageWithoutRepeatingText() {
        val track = OnlineCommentTrack("platform.qq", "MID")
        val calls = mutableListOf<Int>()
        fun load(track: OnlineCommentTrack, page: Int): OnlineCommentPage {
            assertEquals("MID", track.id)
            calls += page
            val comments = (1..20).map { OnlineComment("A", "Comment ${(page - 1) * 20 + it}", 0, it.toLong()) }
            return OnlineCommentPage(if (page == 1) comments.take(5) else emptyList(), comments, page < 6)
        }
        val first = loadCommentBatch(CommentPool("platform.qq", emptyList(), mapOf(track to 1)), load = ::load)
        assertEquals(50, first.comments.size)
        assertEquals(10, first.buffered.size)
        assertEquals(listOf(1, 2, 3), calls)
        val second = loadCommentBatch(first, load = ::load)
        assertEquals(50, second.comments.size)
        assertEquals(listOf(1, 2, 3, 4, 5), calls)
        assertTrue(first.comments.map { it.text }.toSet().intersect(second.comments.map { it.text }.toSet()).isEmpty())
        val third = loadCommentBatch(second, load = ::load)
        assertEquals(20, third.comments.size)
        assertFalse(third.hasMore)
    }

    @Test fun repeatedPagesStopAndFailedPagesRemainRetryable() {
        val track = OnlineCommentTrack("platform.netease", "1")
        val comment = OnlineComment("A", "Same", 0, 1)
        val initial = CommentPool(track.source, emptyList(), mapOf(track to 1))
        var calls = 0
        val repeated = loadCommentBatch(initial) { _, _ -> calls++; OnlineCommentPage(emptyList(), listOf(comment), true) }
        assertEquals(2, calls)
        assertEquals(listOf(comment), repeated.comments)
        assertFalse(repeated.hasMore)
        assertFailsWith<IllegalStateException> { loadCommentBatch(initial) { _, _ -> error("Offline") } }
        val partial = loadCommentBatch(initial) { _, page ->
            if (page == 1) OnlineCommentPage(emptyList(), listOf(comment), true) else error("Offline")
        }
        assertEquals(mapOf(track to 2), partial.nextPages)
    }

    @Test fun danmakuTextHasNoSourcePrefixAndPreservesEmojiBoundaries() {
        assertEquals("Hello world", commentDanmakuText(" Hello\n world "))
        assertEquals("😀".repeat(100) + "…", commentDanmakuText("😀".repeat(101)))
    }
}
