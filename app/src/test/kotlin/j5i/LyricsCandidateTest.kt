package j5i.spatial8d

import j5i.spatial8d.audio.Lyrics
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LyricsCandidateTest {
    @Test
    fun ignoresKugouRowsWithoutDownloadCredentials() {
        val candidates = Lyrics.parseKugouCandidates(JSONObject().apply {
            put("candidates", org.json.JSONArray().apply {
                put(JSONObject("""{"song":"No ID","singer":"Artist","id":"","accesskey":""}"""))
                put(JSONObject("""{"song":"No Key","singer":"Artist","id":"123","accesskey":""}"""))
                put(JSONObject("""{"song":"Valid","singer":"Artist","id":"123","accesskey":"key","duration":180000}"""))
            })
        })

        assertEquals(1, candidates.size)
        assertEquals("Valid", candidates.single().trackName)
        assertEquals("123|key", java.net.URLDecoder.decode(candidates.single().query, "UTF-8"))
    }

    @Test
    fun parsesNeteaseSongIdsAndArtists() {
        val candidates = Lyrics.parseNeteaseCandidates(JSONObject("""
            {
              "result": {
                "songs": [
                  {"id": 186016, "name": "晴天", "duration": 249808,
                   "artists": [{"name": "周杰伦"}]},
                  {"id": 0, "name": "无效", "artists": []},
                  {"id": 2, "name": "", "artists": []}
                ]
              }
            }
        """))

        assertEquals(1, candidates.size)
        assertEquals("186016", candidates.single().query)
        assertEquals("周杰伦", candidates.single().artistName)
        assertTrue(candidates.single().synced)
    }
}
