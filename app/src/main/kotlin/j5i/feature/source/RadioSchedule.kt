package j5i.spatial8d.feature.source
import j5i.spatial8d.feature.ui.*
import j5i.spatial8d.feature.playback.loadRadioReplay
import j5i.spatial8d.feature.video.*
import j5i.spatial8d.feature.update.*
import j5i.spatial8d.feature.cache.*
import j5i.spatial8d.MainActivity
import android.app.Dialog
import android.widget.LinearLayout
import android.widget.ScrollView
import j5i.spatial8d.core.RadioStation
import j5i.spatial8d.ui.ThemeUi
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Calendar
import java.security.MessageDigest
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

internal data class RadioScheduleSource(val provider: String, val id: String)
internal data class RadioProgram(
    val name: String,
    val start: String,
    val end: String,
    val hosts: String,
    val replayUrl: String? = null,
)

private fun radioArtId(stationId: String): String =
    MessageDigest.getInstance("SHA-256").digest(stationId.toByteArray())
        .joinToString("") { "%02x".format(it) }.take(20)

/** 返回已缓存的电台封面文件路径；无缓存时后台拉取喜马拉雅/蜻蜓封面并在主线程回调。 */
internal fun MainActivity.ensureRadioArt(station: RadioStation, onReady: (String?) -> Unit) {
    val prefs = getSharedPreferences("radio_art", android.content.Context.MODE_PRIVATE)
    val dir = java.io.File(filesDir, "radio_images").apply { mkdirs() }
    val cached = prefs.getString(station.id, null)?.let { java.io.File(it) }
        ?.takeIf { it.isFile && it.length() > 0 }?.absolutePath
    if (cached != null) { onReady(cached); return }
    val sources = radioScheduleSources(station.sources.map { it.url })
    if (sources.isEmpty()) { onReady(null); return }
    val target = java.io.File(dir, "${radioArtId(station.id)}.img")
    Thread {
        val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS).build()
        val coverUrl = sources.firstNotNullOfOrNull { source ->
            runCatching {
                val api = if (source.provider == "喜马拉雅")
                    "https://mobile.ximalaya.com/radio-first-page-app/v1/radio?device=ios&radioId=${source.id}"
                else "https://webapi.qtfm.cn/api/pc/radio/${source.id}"
                val json = JSONObject(client.newCall(Request.Builder().url(api)
                    .header("User-Agent", "Mozilla/5.0").build()).execute().use { it.body!!.string() })
                val raw = if (source.provider == "喜马拉雅")
                    json.optJSONObject("data")?.optString("coverLarge").orEmpty()
                else json.optJSONObject("album")?.optString("cover").orEmpty()
                raw.replace("http://", "https://").takeIf { it.startsWith("https://") }
            }.getOrNull()
        }
        val saved = coverUrl?.let { url ->
            runCatching {
                val bytes = client.newCall(Request.Builder().url(url)
                    .header("User-Agent", "Mozilla/5.0").build()).execute().use { resp ->
                    check(resp.isSuccessful)
                    val body = resp.body ?: error("empty radio cover")
                    body.bytes().also { check(it.size in 2048..5_000_000) { "bad radio cover size" } }
                }
                target.writeBytes(bytes)
                prefs.edit().putString(station.id, target.absolutePath).apply()
                target.absolutePath
            }.getOrNull()
        }
        runOnUiThread { onReady(saved) }
    }.start()
}

internal fun MainActivity.openCurrentRadioSchedule() {
    val station = importedStations().firstOrNull { it.id == currentStationId || it.id == radioReplayTarget }
    if (station != null) showRadioSchedule(station) else toast(t("schedule.empty"))
}

internal fun isRadioProgramCurrent(program: RadioProgram, time: String): Boolean =
    if (program.end <= program.start) time >= program.start || time < program.end
    else time >= program.start && time < program.end

internal fun radioScheduleSources(urls: List<String>): List<RadioScheduleSource> = urls.mapNotNull { raw ->
    runCatching {
        val uri = URI(raw)
        val host = uri.host?.lowercase() ?: return@runCatching null
        val pattern = when (host) {
            "live.xmcdn.com" -> "^/live/(\\d+)/"
            "live.ximalaya.com" -> "^/radio-first-page-app/live/(\\d+)/"
            "ls.qingting.fm", "lhttp.qingting.fm", "lhttp.qtfm.cn", "lhttp-hw.qtfm.cn" -> "^/live/(\\d+)(?:/|\\.m3u8)"
            else -> return@runCatching null
        }
        Regex(pattern).find(uri.path)?.groupValues?.get(1)?.let {
            RadioScheduleSource(if (host.contains("qingting") || host.contains("qtfm")) "蜻蜓 FM" else "喜马拉雅", it)
        }
    }.getOrNull()
}.distinct().sortedBy { if (it.provider == "喜马拉雅") 0 else 1 }

internal fun replayStartMillis(url: String): Long? {
    val query = (URI(url).rawQuery ?: return null).replace("&amp;", "&")
    return query.split('&').firstOrNull { it.startsWith("start=") }
        ?.substringAfter('=')?.toLongOrNull()
}

internal fun replayEndMillis(url: String): Long? {
    val query = (URI(url).rawQuery ?: return null).replace("&amp;", "&")
    return query.split('&').firstOrNull { it.startsWith("end=") }
        ?.substringAfter('=')?.toLongOrNull()
}

private fun isRadioReplayUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    if (uri.scheme != "https" || uri.host != "live.ximalaya.com" ||
        !uri.path.startsWith("/radio-first-page-app/history/") || !uri.path.endsWith(".m3u8")) return false
    if (uri.rawQuery.isNullOrBlank()) return false
    val params = uri.rawQuery.split('&').mapNotNull { entry ->
        val parts = entry.split('=', limit = 2)
        parts.takeIf { it.size == 2 && it[0] in setOf("start", "end") && it[1].all(Char::isDigit) }
    }
    return params.size == 2 && params.toSet().size == 2
}

internal fun parseRadioSchedule(source: RadioScheduleSource, json: JSONObject, dayOfWeek: Int): List<List<RadioProgram>> {
    val lists = if (source.provider == "喜马拉雅") {
        val result = json.getJSONObject("result")
        listOf("yesterdaySchedules", "todaySchedules", "tomorrowSchedules").map { result.optJSONArray(it) }
    } else {
        val result = json.getJSONObject("pList")
        listOf(-1, 0, 1).map { offset -> result.optJSONArray((((dayOfWeek - 1 + offset + 7) % 7) + 1).toString()) }
    }
    return lists.map { array ->
        (0 until (array?.length() ?: 0)).mapNotNull { index ->
            val item = array!!.optJSONObject(index) ?: return@mapNotNull null
            val ximalaya = source.provider == "喜马拉雅"
            val name = item.optString(if (ximalaya) "programName" else "title")
            val start = item.optString(if (ximalaya) "startTime" else "start_time").take(5)
            val end = item.optString(if (ximalaya) "endTime" else "end_time").take(5)
            val people = item.optJSONArray(if (ximalaya) "announcerList" else "broadcasters") ?: JSONArray()
            val hosts = (0 until people.length()).mapNotNull { people.optJSONObject(it)?.optString(if (ximalaya) "announcerName" else "username")?.takeIf(String::isNotBlank) }.joinToString("、")
            val replayUrl = if (ximalaya) item.optString("listenBackUrl")
                .replace("http://", "https://")
                .takeIf(::isRadioReplayUrl)
            else null
            if (name.isBlank() || start.length != 5 || end.length != 5) null else RadioProgram(name, start, end, hosts, replayUrl)
        }
    }
}

internal fun radioReplayItem(station: RadioStation, program: RadioProgram): j5i.spatial8d.data.MusicItem {
    val url = requireNotNull(program.replayUrl)
    val id = (station.id + program.name + program.start + url).hashCode().toLong() and 0x7fffffffffffffffL
    val durationSeconds = replayEndMillis(url)?.let { end ->
        replayStartMillis(url)?.let { start -> (end - start).coerceAtLeast(0) / 1000 }
    } ?: 0L
    val duration = String.format(Locale.ROOT, "%02d:%02d", durationSeconds / 60, durationSeconds % 60)
    return j5i.spatial8d.data.MusicItem(
        id = id,
        name = "${station.name} · ${program.name}",
        uri = url,
        artist = "回听 · ${program.start}-${program.end} · $duration",
        album = "FM 回听",
        duration = durationSeconds * 1000,
    )
}

private fun MainActivity.radioProgramRow(
    dialog: Dialog,
    station: RadioStation,
    program: RadioProgram,
    current: Boolean,
    replayable: Boolean,
    index: Int,
): android.view.View {
    val row = android.widget.RelativeLayout(this).apply {
        background = ThemeUi.bgDrawable(
            this@radioProgramRow,
            if (current) palette.control else if (index % 2 == 0) palette.surfaceAlt else palette.surface,
            8f)
        setPadding(ThemeUi.dp(this@radioProgramRow, 8f), ThemeUi.dp(this@radioProgramRow, 8f),
            ThemeUi.dp(this@radioProgramRow, 8f), ThemeUi.dp(this@radioProgramRow, 8f))
    }
    val textColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    textColumn.addView(
        ThemeUi.text(
            this@radioProgramRow,
            "${if (current) "▶ ${t("schedule.live")} · " else ""}${program.name}",
            13f,
            palette,
            role = if (current) ThemeUi.ROLE_ACCENT else ThemeUi.ROLE_TEXT,
        ),
        LinearLayout.LayoutParams(-1, -2),
    )
    textColumn.addView(
        ThemeUi.text(
            this@radioProgramRow,
            "${program.start} - ${program.end}${if (program.hosts.isNotBlank()) " · ${program.hosts}" else ""}${if (replayable) " · ${t("schedule.replay.available")}" else ""}",
            11f,
            palette,
            role = ThemeUi.ROLE_SUB,
        ),
        LinearLayout.LayoutParams(-1, -2),
    )
    val textParams = android.widget.RelativeLayout.LayoutParams(-1, -2).apply {
        addRule(android.widget.RelativeLayout.ALIGN_PARENT_START)
        addRule(android.widget.RelativeLayout.CENTER_VERTICAL)
    }
    if (replayable) {
        val replay = ThemeUi.text(this@radioProgramRow, t("schedule.replay"), 11f, palette, role = ThemeUi.ROLE_ACCENT).apply {
                background = ThemeUi.bgDrawable(this@radioProgramRow, palette.accent, 5f)
                setTextColor(palette.darkInk)
                gravity = android.view.Gravity.CENTER
                includeFontPadding = false
                setLineSpacing(0f, 1f)
                setPadding(ThemeUi.dp(this@radioProgramRow, 7f), 0, ThemeUi.dp(this@radioProgramRow, 7f), 0)
                contentDescription = t("schedule.replay")
                setOnClickListener {
                    dialog.dismiss()
                    val item = runCatching { radioReplayItem(station, program) }.getOrNull()
                    if (item != null) loadRadioReplay(station, item) else toast(t("schedule.replay.failed"))
                }
            }
        val replayId = android.view.View.generateViewId()
        replay.id = replayId
        row.addView(replay, android.widget.RelativeLayout.LayoutParams(
            -2, ThemeUi.dp(this@radioProgramRow, 28f)).apply {
            addRule(android.widget.RelativeLayout.ALIGN_PARENT_END)
            addRule(android.widget.RelativeLayout.CENTER_VERTICAL)
            marginStart = ThemeUi.dp(this@radioProgramRow, 8f)
        })
        textParams.addRule(android.widget.RelativeLayout.START_OF, replayId)
    }
    row.addView(textColumn, textParams)
    return row
}

internal fun MainActivity.showRadioSchedule(station: RadioStation) {
    val sources = radioScheduleSources(station.sources.map { it.url })
    if (sources.isEmpty()) {
        showRadioScheduleDialog(station, emptyList(), empty = true)
        return
    }
    lateinit var dialog: Dialog
    lateinit var content: LinearLayout
    dialog = ThemeUi.showSheet(this, palette, "${station.name} · ${t("source.radio.schedule")}", fullHeight = true, scrollable = false) {
        content = this
    }
    dialog.show()
    val status = ThemeUi.text(this, t("schedule.loading"), 13f, palette, role = ThemeUi.ROLE_SUB)
    content.addView(status)
    Thread {
        val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
        val now = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"))
        val nowMillis = now.timeInMillis
        val result = sources.firstNotNullOfOrNull { source ->
            runCatching {
                val url = if (source.provider == "喜马拉雅") "https://mobile.ximalaya.com/radio-first-page-app/v1/getProgramSchedules?device=ios&radioId=${source.id}"
                    else "https://webapi.qtfm.cn/api/pc/radio/${source.id}"
                val response = client.newCall(Request.Builder().url(url).build()).execute()
                response.use {
                    check(it.isSuccessful)
                    val days = parseRadioSchedule(source, JSONObject(it.body!!.string()), now.get(Calendar.DAY_OF_WEEK))
                    if (days.all(List<RadioProgram>::isEmpty)) null else {
                        val playable = if (source.provider == "喜马拉雅")
                            days.mapIndexed { day, programs -> programs.map { program ->
                                if (day <= 1 && replayEndMillis(program.replayUrl.orEmpty())
                                        ?.let { it <= nowMillis } == true) program
                                else program.copy(replayUrl = null)
                            } }
                        else days
                        source to playable
                    }
                }
            }.getOrNull()
        }
        runOnUiThread {
            if (!dialog.isShowing || isFinishing || isDestroyed) return@runOnUiThread
            content.removeAllViews()
            if (result == null) {
                content.addView(ThemeUi.text(this, t("schedule.failed"), 13f, palette, role = ThemeUi.ROLE_SUB))
                return@runOnUiThread
            }
            val (source, days) = result
            content.addView(ThemeUi.text(this, t("schedule.source").format(source.provider), 11f, palette, role = ThemeUi.ROLE_SUB))
            val tabs = ThemeUi.row(this)
            content.addView(tabs)
            val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val scroll = ScrollView(this).apply { addView(rows) }
            content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            fun render(day: Int) {
                tabs.removeAllViews()
                listOf(t("schedule.yesterday"), t("schedule.today"), t("schedule.tomorrow")).forEachIndexed { index, label ->
                    tabs.addView(ThemeUi.button(this, palette, label, if (index == day) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL) { render(index) }, LinearLayout.LayoutParams(0, ThemeUi.dp(this, 40f), 1f))
                }
                rows.removeAllViews()
                val clock = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"))
                val time = "%02d:%02d".format(clock.get(Calendar.HOUR_OF_DAY), clock.get(Calendar.MINUTE))
                var active: android.view.View? = null
                days[day].forEachIndexed { index, program ->
                    val current = day == 1 && isRadioProgramCurrent(program, time)
                    val replayable = !current && day <= 1 && program.replayUrl != null &&
                        replayEndMillis(program.replayUrl!!)?.let { it <= nowMillis } == true
                    val row = radioProgramRow(dialog, station, program, current, replayable, index)
                    rows.addView(row)
                    if (current) active = row
                }
                if (days[day].isEmpty()) rows.addView(ThemeUi.text(this, t("schedule.no_programs"), 13f, palette, role = ThemeUi.ROLE_SUB))
                scroll.post { scroll.scrollTo(0, active?.top ?: 0) }
            }
            render(1)
        }
    }.start()
}

private fun MainActivity.showRadioScheduleDialog(station: RadioStation, days: List<List<RadioProgram>>, empty: Boolean = false) {
    lateinit var dialog: Dialog
    dialog = ThemeUi.showSheet(this, palette, "${station.name} · ${t("source.radio.schedule")}", fullHeight = true, scrollable = false) {
        if (empty || days.size != 3 || days.all(List<RadioProgram>::isEmpty)) {
            addView(ThemeUi.text(this@showRadioScheduleDialog, t("schedule.empty"), 13f, palette, role = ThemeUi.ROLE_SUB))
            return@showSheet
        }
        val tabs = ThemeUi.row(this@showRadioScheduleDialog)
        addView(tabs)
        val rows = LinearLayout(this@showRadioScheduleDialog).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this@showRadioScheduleDialog).apply { addView(rows) }
        addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        fun render(day: Int) {
            tabs.removeAllViews()
            listOf(t("schedule.yesterday"), t("schedule.today"), t("schedule.tomorrow")).forEachIndexed { index, label ->
                tabs.addView(ThemeUi.button(this@showRadioScheduleDialog, palette, label, if (index == day) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL) { render(index) }, LinearLayout.LayoutParams(0, ThemeUi.dp(this@showRadioScheduleDialog, 40f), 1f))
            }
            rows.removeAllViews()
            val clock = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"))
            val time = "%02d:%02d".format(clock.get(Calendar.HOUR_OF_DAY), clock.get(Calendar.MINUTE))
            var active: android.view.View? = null
            days[day].forEachIndexed { index, program ->
                val current = day == 1 && isRadioProgramCurrent(program, time)
                val replayable = !current && day <= 1 && program.replayUrl != null &&
                    replayEndMillis(program.replayUrl!!)?.let { it <= clock.timeInMillis } == true
                val row = radioProgramRow(dialog, station, program, current, replayable, index)
                rows.addView(row)
                if (current) active = row
            }
            if (days[day].isEmpty()) rows.addView(ThemeUi.text(this@showRadioScheduleDialog, t("schedule.no_programs"), 13f, palette, role = ThemeUi.ROLE_SUB))
            scroll.post { scroll.scrollTo(0, active?.top ?: 0) }
        }
        render(1)
    }
    dialog.show()
}
