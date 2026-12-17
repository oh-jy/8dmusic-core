package j5i.spatial8d.data

import android.content.Context
import android.content.SharedPreferences

/**
 * 听歌历史埋点：MainActivity 每 30 秒调用 [tick]，会话结束时调用 [flush]。
 * 会话边界：切歌、暂停超过 5 分钟、播放完成、应用退出。
 */
class PlaybackHistoryTracker(
    context: Context,
    private val store: PlaybackHistoryStore,
) {
    private val preferences: SharedPreferences =
        context.getSharedPreferences("playbackHistoryTracker", Context.MODE_PRIVATE)

    private var key: String? = null
    private var meta: TrackMeta? = null
    private var currentSource = ""
    private var sessionStart = 0L
    private var accumulatedSeconds = 0
    private var persistedSeconds = 0
    private var lastTickAt = 0L
    private var lastPlayingAt = 0L

    fun onTrackChanged(
        trackKey: String,
        item: MusicItem,
        source: String,
        nowMillis: Long = System.currentTimeMillis(),
        playing: Boolean = true,
    ) {
        flush(nowMillis, playing)
        key = trackKey
        meta = TrackMeta(item.name, item.artist, item.album, item.uri)
        currentSource = source
        sessionStart = nowMillis
        accumulatedSeconds = 0
        persistedSeconds = 0
        lastTickAt = nowMillis
        lastPlayingAt = if (playing) nowMillis else 0L
    }

    fun tick(nowMillis: Long = System.currentTimeMillis(), playing: Boolean = true) {
        val currentKey = key ?: return
        val last = lastTickAt
        if (last == 0L) {
            lastTickAt = nowMillis
            if (playing) lastPlayingAt = nowMillis
            return
        }
        if (!playing) {
            lastTickAt = nowMillis
            if (lastPlayingAt > 0 && nowMillis - lastPlayingAt > SESSION_GAP_MS) {
                sessionStart = nowMillis
                accumulatedSeconds = 0
                persistedSeconds = 0
            }
            return
        }
        val delta = ((nowMillis - last) / 1000).toInt()
        lastTickAt = nowMillis
        // 暂停超过 5 分钟或进程重建后的间隔不计入收听。
        if (lastPlayingAt > 0 && nowMillis - lastPlayingAt > SESSION_GAP_MS) {
            sessionStart = nowMillis
            accumulatedSeconds = 0
            persistedSeconds = 0
        } else if (delta > 0) {
            accumulatedSeconds += delta
        }
        lastPlayingAt = nowMillis
        if (accumulatedSeconds >= MIN_SESSION_SECONDS &&
            accumulatedSeconds - persistedSeconds >= CHECKPOINT_SECONDS) {
            persist(currentKey)
        }
    }

    fun flush(nowMillis: Long = System.currentTimeMillis(), playing: Boolean = true) {
        val currentKey = key ?: return
        val delta = if (playing && lastTickAt > 0) ((nowMillis - lastTickAt) / 1000).toInt() else 0
        lastTickAt = 0
        lastPlayingAt = 0
        if (delta in 1..SESSION_GAP_SECONDS) accumulatedSeconds += delta
        if (accumulatedSeconds >= MIN_SESSION_SECONDS) {
            persist(currentKey)
        }
        key = null
        meta = null
        currentSource = ""
        sessionStart = 0
        accumulatedSeconds = 0
        persistedSeconds = 0
    }

    /** 暂停或临时查看统计时落盘当前进度，不结束本次会话。 */
    fun checkpoint() {
        val currentKey = key ?: return
        if (accumulatedSeconds >= MIN_SESSION_SECONDS) persist(currentKey)
    }

    private fun persist(currentKey: String) {
        val source = currentSource.ifBlank { sourceFor(currentKey) }
        store.record(PlaybackHistoryEntry(
            trackKey = currentKey,
            name = meta?.name.orEmpty(),
            artist = meta?.artist.orEmpty(),
            album = meta?.album.orEmpty(),
            playedAt = sessionStart,
            listenedSeconds = accumulatedSeconds,
            source = source,
            uri = meta?.uri.orEmpty(),
        ))
        persistedSeconds = accumulatedSeconds
    }

    private fun sourceFor(trackKey: String): String = when {
        trackKey.startsWith("radio:") -> "radio"
        trackKey.startsWith("http://") || trackKey.startsWith("https://") ||
            trackKey.startsWith("online://") || trackKey.startsWith("plugin:") -> "online"
        else -> "local"
    }

    private data class TrackMeta(val name: String, val artist: String, val album: String, val uri: String)

    companion object {
        /** 播放不足 10 秒的试听不建立记录，也不纳入统计。 */
        private const val MIN_SESSION_SECONDS = MIN_PLAYBACK_HISTORY_SECONDS
        /** 两次 tick 间隔超过 5 分钟视为新会话。 */
        private const val SESSION_GAP_SECONDS = 300
        private const val SESSION_GAP_MS = SESSION_GAP_SECONDS * 1000L
        /** 播放中每累计 5 秒更新一次时长；同一会话只更新同一条记录。 */
        private const val CHECKPOINT_SECONDS = 5
    }
}
