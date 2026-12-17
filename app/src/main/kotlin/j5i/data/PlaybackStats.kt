package j5i.spatial8d.data

import j5i.spatial8d.audio.Lyrics
import j5i.spatial8d.audio.MediaMetadataText
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** 供统计页消费的只读聚合视图；全部纯函数，可离线单测。 */
data class PlaybackStats(
    val entries: List<PlaybackHistoryEntry>,
) {
    private val zone: TimeZone = TimeZone.getDefault()
    private val countedEntries = entries.filter { it.listenedSeconds >= MIN_PLAYBACK_HISTORY_SECONDS }

    fun listenedSecondsBetween(startMillis: Long, endMillis: Long): Int =
        countedEntries.filter { it.playedAt in startMillis until endMillis }.sumOf { it.listenedSeconds }

    fun todaySeconds(nowMillis: Long = System.currentTimeMillis()): Int =
        listenedSecondsBetween(startOfDay(nowMillis), nowMillis + 1)

    fun weekSeconds(nowMillis: Long = System.currentTimeMillis()): Int =
        listenedSecondsBetween(startOfDay(nowMillis) - 6 * 86_400_000L, nowMillis + 1)

    fun streakDays(nowMillis: Long = System.currentTimeMillis()): Int {
        val days = countedEntries.map { HistoryTime.dayKey(it.playedAt, zone) }.toSet()
        if (days.isEmpty()) return 0
        var streak = 0
        var cursor = startOfDay(nowMillis)
        if (HistoryTime.dayKey(cursor, zone) !in days) cursor -= 86_400_000L
        while (HistoryTime.dayKey(cursor, zone) in days) {
            streak += 1
            cursor -= 86_400_000L
        }
        return streak
    }

    fun topArtist(): String? = artistTotals(1).firstOrNull()?.first

    fun artistTotals(limit: Int = 5): List<Pair<String, Int>> =
        countedEntries.filter { MediaMetadataText.artist(it.artist).isNotEmpty() }
            .groupBy { MediaMetadataText.artist(it.artist) }
            .mapValues { (_, rows) -> rows.sumOf { it.listenedSeconds } }
            .entries.sortedByDescending { it.value }.take(limit).map { it.key to it.value }

    fun trackTotals(limit: Int = 20): List<Pair<PlaybackHistoryEntry, Int>> =
        countedEntries.groupBy { it.trackKey }
            .map { (_, rows) -> rows.maxByOrNull { it.playedAt }!! to rows.sumOf { it.listenedSeconds } }
            .sortedByDescending { it.second }.take(limit)

    /** 同一首歌跨来源/链接合并，按累计播放时长降序；代表记录取最近一次播放。 */
    fun songTotals(limit: Int = 20): List<Pair<PlaybackHistoryEntry, Int>> =
        countedEntries.groupBy { entry ->
            val title = Lyrics.displaySongTitle(entry.name, entry.artist).lowercase(Locale.ROOT)
            val artist = entry.artist.trim().lowercase(Locale.ROOT)
            "$title|$artist"
        }
            .map { (_, rows) -> rows.maxByOrNull { it.playedAt }!! to rows.sumOf { it.listenedSeconds } }
            .sortedWith(compareByDescending<Pair<PlaybackHistoryEntry, Int>> { it.second }
                .thenByDescending { it.first.playedAt })
            .take(limit)

    fun recentTracks(limit: Int = 20): List<PlaybackHistoryEntry> =
        countedEntries.sortedByDescending { it.playedAt }.take(limit)

    /** 最近 days 天，每天收听秒数；返回按日期升序的 dayKey→seconds 映射。 */
    fun dailySeconds(days: Int = 14, nowMillis: Long = System.currentTimeMillis()):
        List<Pair<String, Int>> {
        val byDay = countedEntries.groupBy { HistoryTime.dayKey(it.playedAt, zone) }
            .mapValues { (_, rows) -> rows.sumOf { it.listenedSeconds } }
        return (days - 1 downTo 0).map { offset ->
            val day = startOfDay(nowMillis) - offset * 86_400_000L
            HistoryTime.dayKey(day, zone) to byDay.getOrDefault(HistoryTime.dayKey(day, zone), 0)
        }
    }

    /** 5 个时段 × 7 天的热力矩阵；行 = 时段，列 = 周一~周日。 */
    fun weekdayHourMatrix(nowMillis: Long = System.currentTimeMillis()): List<IntArray> {
        val matrix = List(5) { IntArray(7) }
        val weekStart = startOfWeek(nowMillis)
        countedEntries.filter { it.playedAt >= weekStart }.forEach { entry ->
            val calendar = Calendar.getInstance(zone, Locale.US).apply { timeInMillis = entry.playedAt }
            val dayIndex = (calendar.get(Calendar.DAY_OF_WEEK) + 5) % 7
            matrix[HistoryTime.hourBucket(entry.playedAt, zone)][dayIndex] += entry.listenedSeconds
        }
        return matrix
    }

    /** 本地/在线/电台三段收听时长；电台含 FM 与回听。 */
    fun sourceBreakdown(startMillis: Long, endMillis: Long): Map<String, Int> =
        countedEntries.filter { it.playedAt in startMillis until endMillis }
            .groupBy { it.source }
            .mapValues { (_, rows) -> rows.sumOf { it.listenedSeconds } }

    private fun startOfDay(millis: Long): Long {
        val calendar = Calendar.getInstance(zone, Locale.US).apply {
            timeInMillis = millis
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        return calendar.timeInMillis
    }

    private fun startOfWeek(millis: Long): Long {
        val calendar = Calendar.getInstance(zone, Locale.US).apply {
            timeInMillis = millis
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        calendar.firstDayOfWeek = Calendar.MONDAY
        calendar.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
        return calendar.timeInMillis
    }
}
