package j5i.spatial8d.provider

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import j5i.spatial8d.ui.AppLanguage

/** Official-site login only; the plugin receives the resulting cookie, never a WebView. */
internal object ProviderLogin {
    data class Site(val url: String, val cookieUrls: List<String>)

    fun site(id: String): Site? = when {
        id == "platform.qq" -> Site(qqUrl(), listOf("https://y.qq.com/", "https://y.qq.com/portal/wx_redirect.html", "https://qq.com/", "https://u.y.qq.com/"))
        id == "platform.bilibili" -> Site("https://passport.bilibili.com/login", listOf("https://www.bilibili.com/"))
        id == "platform.netease" -> Site("https://music.163.com/#/login", listOf("https://music.163.com/"))
        id == "platform.kugou" -> Site("https://www.kugou.com/", listOf("https://www.kugou.com/"))
        else -> null
    }

    fun hasCredentials(id: String, rawCookie: String): Boolean {
        val cookie = ProviderCookie.normalize(rawCookie)
        val fields = cookie.split(';').mapNotNull {
            val at = it.indexOf('=')
            if (at <= 0) null else it.substring(0, at).trim() to it.substring(at + 1).trim()
        }.toMap()
        fun has(name: String) = fields[name]?.isNotBlank() == true
        return when (id) {
            "platform.qq" -> listOf("qqmusic_key", "qm_keyst", "music_key").any(::has) && (has("wxuin") || has("uin"))
            "platform.bilibili" -> has("SESSDATA")
            "platform.netease" -> has("MUSIC_U")
            "platform.kugou" -> has("KugooID") || has("KugooSID")
            else -> fields.isNotEmpty()
        }
    }

    private fun readCookies(manager: CookieManager, site: Site): String {
        manager.flush()
        return ProviderCookie.normalize(site.cookieUrls.mapNotNull(manager::getCookie).joinToString("; "))
    }

    fun open(context: Context, id: String, done: (String?) -> Unit): Dialog? {
        fun t(key: String) = AppLanguage.text(context, key)
        val site = site(id) ?: run { done(t("plugin.login.unsupported")); return null }
        val manager = CookieManager.getInstance().apply { setAcceptCookie(true) }
        val view = WebView(context)
        val dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        var completed = false
        var reportedSaveFailure = false
        var openedAt = 0L
        val content = FrameLayout(context)
        val close = TextView(context).apply {
            text = "×"; textSize = 28f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            contentDescription = t("plugin.login.close"); setBackgroundColor(0x66000000)
            setOnClickListener { dialog.dismiss() }
        }
        content.addView(view, FrameLayout.LayoutParams(-1, -1))
        content.addView(close, FrameLayout.LayoutParams(56, 56, Gravity.TOP or Gravity.END))
        val finish = TextView(context).apply {
            text = t("plugin.login.finish"); textSize = 13f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            contentDescription = t("plugin.login.finish_description")
            setBackgroundColor(0x66000000)
            setPadding(28, 0, 28, 0)
            setOnClickListener {
                val cookie = readCookies(manager, site)
                if (!hasCredentials(id, cookie)) { text = t("plugin.login.no_credentials"); return@setOnClickListener }
                val result = runCatching { ProviderCredentials(context).save(id, cookie); ProviderLoginBackup.save(context, id, cookie) }
                if (result.isSuccess) {
                    completed = true
                    done(null)
                    dialog.dismiss()
                } else {
                    close.text = "!"
                    done(t("plugin.login.backup_failed"))
                }
            }
        }
        content.addView(finish, FrameLayout.LayoutParams(-2, 56, Gravity.TOP or Gravity.START))
        val checkCookies = object : Runnable {
            override fun run() {
                if (completed || !dialog.isShowing) return
                val cookie = readCookies(manager, site)
                val valid = hasCredentials(id, cookie)
                if (valid && System.currentTimeMillis() - openedAt >= 1500) {
                    val result = runCatching { ProviderCredentials(context).save(id, cookie); ProviderLoginBackup.save(context, id, cookie) }
                    if (result.isSuccess) {
                        completed = true
                        done(null)
                        dialog.dismiss()
                    } else {
                        close.text = "!"
                        if (!reportedSaveFailure) {
                            reportedSaveFailure = true
                            done(t("plugin.login.backup_failed"))
                        }
                    }
                } else view.postDelayed(this, 1000)
            }
        }
        dialog.setContentView(content, ViewGroup.LayoutParams(-1, -1))
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnDismissListener {
            android.util.Log.i("8DProviderLogin", "dialog dismissed provider=$id completed=$completed")
            view.removeCallbacks(checkCookies); view.destroy()
        }
        view.setOnKeyListener { _, keyCode, event ->
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK && event.action == android.view.KeyEvent.ACTION_UP && view.canGoBack()) {
                view.goBack(); true
            } else false
        }
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            if (id == "platform.qq" || id == "platform.kugou")
                userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/130.0.0.0 Safari/537.36"
        }
        manager.setAcceptThirdPartyCookies(view, true)
        view.webChromeClient = WebChromeClient()
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(web: WebView, url: String) {
                view.removeCallbacks(checkCookies)
                view.post(checkCookies)
            }
        }
        dialog.show()
        android.util.Log.i("8DProviderLogin", "dialog shown provider=$id")
        openedAt = System.currentTimeMillis()
        view.loadUrl(site.url)
        return dialog
    }

    private fun qqUrl(): String {
        val returnUrl = "https://y.qq.com/portal/wx_redirect.html?login_type=2&surl=" +
            java.net.URLEncoder.encode("https://y.qq.com/", "UTF-8")
        return "https://open.weixin.qq.com/connect/qrconnect?appid=wx48db31d50e334801&redirect_uri=" +
            java.net.URLEncoder.encode(returnUrl, "UTF-8") + "&response_type=code&scope=snsapi_login&state=8dmusic"
    }
}

internal object ProviderCookie {
    private val attributes = setOf("path", "domain", "expires", "max-age", "secure", "httponly", "samesite")

    fun normalize(raw: String): String {
        val trimmed = raw.trim().removePrefix("\uFEFF").trim()
        val value = if (trimmed.startsWith("Cookie:", ignoreCase = true)) trimmed.substring(7).trim() else trimmed
        val fields = linkedMapOf<String, String>()
        value.split(';', '\n', '\r').forEach { part ->
            val at = part.indexOf('=')
            if (at <= 0) return@forEach
            val key = part.substring(0, at).trim()
            if (key.isNotEmpty() && key.lowercase() !in attributes) fields[key] = part.substring(at + 1).trim()
        }
        return fields.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun field(cookie: String, name: String): String = cookie.split(';').firstNotNullOfOrNull {
        val at = it.indexOf('=')
        if (at > 0 && it.substring(0, at).trim() == name) it.substring(at + 1).trim() else null
    } ?: ""
}
