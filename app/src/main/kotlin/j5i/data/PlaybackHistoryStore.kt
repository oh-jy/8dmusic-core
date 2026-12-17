package j5i.spatial8d.data

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** 不足 10 秒的试听不进入最近播放和统计。 */
const val MIN_PLAYBACK_HISTORY_SECONDS = 10

/** 单次完整听歌会话：切歌、暂停超时或播放完成时落一条。 */
data class PlaybackHistoryEntry(
    val trackKey: String,
    val name: String,
    val artist: String,
    val album: String,
    val playedAt: Long,
    val listenedSeconds: Int,
    val source: String,
    /** 实际播放地址；旧记录回退到稳定 trackKey。 */
    val uri: String = "",
)

/** UTC 日历算术；日期分组与时区无关，时段按设备本地时区取。 */
internal object HistoryTime {
    fun dayKey(epochMillis: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val calendar = Calendar.getInstance(zone, Locale.US).apply { timeInMillis = epochMillis }
        val year = calendar.get(Calendar.YEAR)
        val month = calendar.get(Calendar.MONTH) + 1
        val day = calendar.get(Calendar.DAY_OF_MONTH)
        return "%04d-%02d-%02d".format(Locale.US, year, month, day)
    }

    /** 时段桶：0 凌晨 0-6，1 上午 6-12，2 下午 12-18，3 晚上 18-23，4 深夜 23-24。 */
    fun hourBucket(epochMillis: Long, zone: TimeZone = TimeZone.getDefault()): Int {
        val calendar = Calendar.getInstance(zone, Locale.US).apply { timeInMillis = epochMillis }
        return when (calendar.get(Calendar.HOUR_OF_DAY)) {
            in 0..5 -> 0
            in 6..11 -> 1
            in 12..17 -> 2
            in 18..22 -> 3
            else -> 4
        }
    }
}

/** 听歌历史：SharedPreferences JSON 存储，滚动窗口 90 天 / 上限 5000 条。 */
class PlaybackHistoryStore(private val preferences: SharedPreferences) {

    fun record(entry: PlaybackHistoryEntry) {
        if (entry.listenedSeconds < MIN_PLAYBACK_HISTORY_SECONDS || entry.trackKey.isBlank()) return
        val entries = readAll().toMutableList()
        entries.removeAll { it.trackKey == entry.trackKey && it.playedAt == entry.playedAt }
        entries.add(entry)
        write(entries.filterRecent().trim())
    }

    fun entries(): List<PlaybackHistoryEntry> = readAll()
        .filter { it.listenedSeconds >= MIN_PLAYBACK_HISTORY_SECONDS }
        .sortedByDescending { it.playedAt }

    fun clear() {
        preferences.edit().remove(KEY).apply()
    }

    fun remove(entry: PlaybackHistoryEntry) = removeEntries(setOf(historyId(entry)))

    fun remove(entries: Collection<PlaybackHistoryEntry>) =
        removeEntries(entries.map(::historyId).toSet())

    private fun removeEntries(ids: Set<String>) {
        if (ids.isEmpty()) return
        val kept = readAll().filterNot { historyId(it) in ids }
        write(kept)
    }

    fun clearOlderThan(cutoffMillis: Long) {
        val kept = readAll().filter { it.playedAt >= cutoffMillis }
        write(kept)
    }

    private fun List<PlaybackHistoryEntry>.filterRecent(): List<PlaybackHistoryEntry> {
        val cutoff = System.currentTimeMillis() - RETENTION_DAYS * 86_400_000L
        return filter { it.playedAt >= cutoff }
    }

    private fun List<PlaybackHistoryEntry>.trim(): List<PlaybackHistoryEntry> =
        sortedByDescending { it.playedAt }.take(MAX_ENTRIES)

    private fun readAll(): List<PlaybackHistoryEntry> = runCatching {
        val array = JSONArray(preferences.getString(KEY, "[]"))
        (0 until array.length()).mapNotNull { index ->
            val row = array.optJSONObject(index) ?: return@mapNotNull null
            PlaybackHistoryEntry(
                trackKey = row.optString("trackKey"),
                name = row.optString("name"),
                artist = row.optString("artist"),
                album = row.optString("album"),
                playedAt = row.optLong("playedAt"),
                listenedSeconds = row.optInt("listenedSeconds"),
                source = row.optString("source", "local"),
                uri = row.optString("uri").ifBlank {
                    row.optString("trackKey").takeUnless { it.startsWith("radio:") }.orEmpty()
                },
            )
        }
    }.getOrDefault(emptyList())

    private fun write(entries: List<PlaybackHistoryEntry>) {
        val array = JSONArray()
        entries.sortedByDescending { it.playedAt }.forEach { entry ->
            array.put(JSONObject().apply {
                put("trackKey", entry.trackKey)
                put("name", entry.name)
                put("artist", entry.artist)
                put("album", entry.album)
                put("playedAt", entry.playedAt)
                put("listenedSeconds", entry.listenedSeconds)
                put("source", entry.source)
                put("uri", entry.uri)
            })
        }
        preferences.edit().putString(KEY, array.toString()).apply()
    }

    companion object {
        private const val KEY = "playbackHistory"
        private const val RETENTION_DAYS = 90L
        private const val MAX_ENTRIES = 5000
    }
}

/** 同一时刻同一首歌只对应一条历史，作为删除的稳定标识。 */
internal fun historyId(entry: PlaybackHistoryEntry): String = "${entry.playedAt}|${entry.trackKey}"
