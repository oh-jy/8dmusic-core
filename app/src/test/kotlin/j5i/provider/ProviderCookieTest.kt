package j5i.spatial8d.provider

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProviderCookieTest {
    @Test fun acceptsCaseInsensitiveCookieHeader() {
        assertEquals("SESSDATA=value", ProviderCookie.normalize("cookie: SESSDATA=value; Path=/"))
    }
    @Test fun restoresOldCookieFilesWithoutPersistingAttributes() {
        val raw = "\uFEFFCookie: qqmusic_key=secret; wxuin=123\nPath=/; Domain=.qq.com; expires=never"
        val cookie = ProviderCookie.normalize(raw)
        assertEquals("secret", ProviderCookie.field(cookie, "qqmusic_key"))
        assertEquals("123", ProviderCookie.field(cookie, "wxuin"))
        assertEquals("qqmusic_key=secret; wxuin=123", cookie)
    }

    @Test fun validatesCredentialsAgainstEachPlatform() {
        assertTrue(ProviderLogin.hasCredentials("platform.qq", "qm_keyst=key; wxuin=123"))
        assertTrue(ProviderLogin.hasCredentials("platform.qq", "music_key=key; uin=123"))
        assertFalse(ProviderLogin.hasCredentials("platform.qq", "qqmusic_key=key"))
        assertFalse(ProviderLogin.hasCredentials("platform.qq", "wxuin=123"))
        assertTrue(ProviderLogin.hasCredentials("platform.bilibili", "SESSDATA=session"))
        assertTrue(ProviderLogin.hasCredentials("platform.netease", "MUSIC_U=session"))
        assertTrue(ProviderLogin.hasCredentials("platform.kugou", "KugooSID=session"))
        assertFalse(ProviderLogin.hasCredentials("platform.kugou", "kg_mid=session"))
    }
}
