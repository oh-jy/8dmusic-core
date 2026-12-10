package j5i.spatial8d
import j5i.spatial8d.feature.ui.*
import j5i.spatial8d.feature.playback.*
import j5i.spatial8d.feature.source.*
import j5i.spatial8d.feature.video.*
import j5i.spatial8d.feature.update.*
import j5i.spatial8d.feature.cache.*

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RadioScheduleTest {
    @Test fun sourcesRequireKnownHostsAndPaths() {
        val sources = radioScheduleSources(listOf("https://live.xmcdn.com/live/132/64.m3u8", "https://lhttp-hw.qtfm.cn/live/1502/64k.mp3", "https://evil.example/live/123/64k.mp3"))
        assertEquals(listOf(RadioScheduleSource("喜马拉雅", "132"), RadioScheduleSource("蜻蜓 FM", "1502")), sources)
    }

    @Test fun qingtingDaysWrapAndProgramsParse() {
        val data = JSONObject("""{"pList":{"7":[{"title":"晚间","start_time":"22:00:00","end_time":"00:00:00","broadcasters":[{"username":"主播"}]}],"1":[],"2":[]}}""")
        val days = parseRadioSchedule(RadioScheduleSource("蜻蜓 FM", "1502"), data, 1)
        assertEquals(RadioProgram("晚间", "22:00", "00:00", "主播", null), days[0].single())
        assertTrue(days[1].isEmpty())
        assertTrue(isRadioProgramCurrent(days[0].single(), "23:00"))
        assertFalse(isRadioProgramCurrent(days[0].single(), "12:00"))
    }

    @Test fun ximalayaDaysParse() {
        val data = JSONObject("""{"result":{"todaySchedules":[{"programName":"节目","startTime":"12:00","endTime":"13:00","announcerList":[{"announcerName":"佳蕊"}],"listenBackUrl":"http://live.ximalaya.com/radio-first-page-app/history/132/24.m3u8?start=1&end=2"}]}}""")
        val days = parseRadioSchedule(RadioScheduleSource("喜马拉雅", "132"), data, 4)
        assertEquals(RadioProgram("节目", "12:00", "13:00", "佳蕊", "https://live.ximalaya.com/radio-first-page-app/history/132/24.m3u8?start=1&end=2"), days[1].single())
    }

    @Test fun replayUrlOnlyAcceptsKnownXimalayaHistory() {
        val data = JSONObject("""{"result":{"todaySchedules":[
            {"programName":"有效","startTime":"01:00","endTime":"02:00","listenBackUrl":"http://live.ximalaya.com/radio-first-page-app/history/132/24.m3u8?start=1&end=2"},
            {"programName":"外部","startTime":"02:00","endTime":"03:00","listenBackUrl":"https://evil.example/history.m3u8"},
            {"programName":"直播","startTime":"03:00","endTime":"04:00","listenBackUrl":"http://live.ximalaya.com/radio-first-page-app/history/132/24.m3u8?token=secret"}
        ]}}""")
        val days = parseRadioSchedule(RadioScheduleSource("喜马拉雅", "132"), data, 1)
        assertEquals("https://live.ximalaya.com/radio-first-page-app/history/132/24.m3u8?start=1&end=2", days[1][0].replayUrl)
        assertNull(days[1][1].replayUrl)
        assertNull(days[1][2].replayUrl)
    }

    @Test fun replayItemUsesHttpsHistoryUrl() {
        val station = j5i.spatial8d.core.RadioStation("ximalaya/132", "测试台", "", "", "", "", "", emptyList())
        val program = RadioProgram("节目", "12:00", "13:00", "", "https://live.ximalaya.com/radio-first-page-app/history/132/24.m3u8?start=1&end=2")
        val item = radioReplayItem(station, program)
        assertEquals(program.replayUrl, item.uri)
        assertEquals("FM 回听", item.album)
    }

    @Test fun replayStartMillisParsesKnownStart() {
        assertEquals(123L, replayStartMillis("https://live.ximalaya.com/radio-first-page-app/history/132/24.m3u8?start=123&end=456"))
        assertNull(replayStartMillis("https://live.ximalaya.com/radio-first-page-app/history/132/24.m3u8?end=456"))
    }

    @Test fun replayStartMillisHandlesEncodedAmpersand() {
        assertEquals(123L, replayStartMillis("https://live.ximalaya.com/radio-first-page-app/history/132/24.m3u8?start=123&amp;end=456"))
        assertEquals(456L, replayEndMillis("https://live.ximalaya.com/radio-first-page-app/history/132/24.m3u8?start=123&amp;end=456"))
    }

    @Test fun replayItemHasFullDuration() {
        val station = j5i.spatial8d.core.RadioStation("ximalaya/132", "测试台", "", "", "", "", "", emptyList())
        val program = RadioProgram("节目", "06:00", "07:00", "", "https://live.ximalaya.com/radio-first-page-app/history/132/24.m3u8?start=1000&end=3601000")
        val item = radioReplayItem(station, program)
        assertEquals(3600_000L, item.duration)
        assert(item.artist.contains("60:00"))
    }
}
