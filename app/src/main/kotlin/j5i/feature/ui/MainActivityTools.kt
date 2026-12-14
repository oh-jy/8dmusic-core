package j5i.spatial8d.feature.ui
import j5i.spatial8d.feature.playback.*
import j5i.spatial8d.feature.source.*
import j5i.spatial8d.feature.video.*
import j5i.spatial8d.feature.update.*
import j5i.spatial8d.feature.cache.*
import j5i.spatial8d.MainActivity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.InputType
import android.text.format.Formatter
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import j5i.spatial8d.ui.ThemeUi
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun MainActivity.showToolsSheet() {
    val activity = this
    val lookup = ThemeUi.button(this, palette, t("tools.lookup"), ThemeUi.ROLE_ACCENT_FILL)
    val replace = ThemeUi.button(this, palette, t("tools.replace"))
    val ttsButton = ThemeUi.button(this, palette, t("tools.tts"))
    listOf(lookup, replace, ttsButton).forEach { it.maxLines = 1; it.ellipsize = android.text.TextUtils.TruncateAt.END }
    val panels = FrameLayout(this)
    val editor = replaceTextPanel().apply { visibility = View.GONE }
    panels.addView(editor, FrameLayout.LayoutParams(-1, -1))
    val web = ipLookupPanel()
    panels.addView(web, FrameLayout.LayoutParams(-1, -1))
    val tts = ttsPanel().apply { view.visibility = View.GONE }
    panels.addView(tts.view, FrameLayout.LayoutParams(-1, -1))
    fun select(mode: Int) {
        web.visibility = if (mode == 0) View.VISIBLE else View.GONE
        editor.visibility = if (mode == 1) View.VISIBLE else View.GONE
        tts.view.visibility = if (mode == 2) View.VISIBLE else View.GONE
        listOf(lookup, replace, ttsButton).forEachIndexed { index, button ->
            button.tag = if (index == mode) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL
            ThemeUi.applyButton(button, palette)
        }
    }
    lookup.setOnClickListener { select(0) }
    replace.setOnClickListener { select(1) }
    ttsButton.setOnClickListener { select(2) }
    val dialog = ThemeUi.showSheet(this, palette, t("tools"), cancelLabel = t("close"), fullHeight = true, scrollable = false) {
        addView(ThemeUi.row(activity).apply {
            addView(lookup, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ThemeUi.dp(activity, 4f) })
            addView(replace, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ThemeUi.dp(activity, 4f) })
            addView(ttsButton, LinearLayout.LayoutParams(0, -2, 1f))
        })
        addView(panels, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = ThemeUi.dp(activity, 8f) })
    }
    dialog.setOnShowListener { dialog.window?.setLayout(-1, -1) }
    dialog.setOnDismissListener {
        panels.removeView(web)
        web.stopLoading()
        web.destroy()
        tts.shutdown()
    }
    dialog.show()
    web.loadUrl("https://site.ip138.com/")
}

private class TtsTool(val view: View, val shutdown: () -> Unit)

private fun MainActivity.ttsPanel(): TtsTool {
    val activity = this
    var engine: TextToSpeech? = null
    var ready = false
    var closed = false
    var language = Locale.SIMPLIFIED_CHINESE
    var speed = 1.0f
    var pitch = 1.0f
    var saving = false
    var saveId: String? = null
    var saveCache: File? = null
    var saveName: String? = null
    var playUri: Uri? = null
    var player: android.media.MediaPlayer? = null
    lateinit var updateButtons: () -> Unit

    val status = ThemeUi.text(this, t("tools.tts.initializing"), 12f, palette, role = ThemeUi.ROLE_SUB)
    val input = ThemeUi.input(this, palette, t("tools.tts.text")).apply {
        setSingleLine(false)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        gravity = Gravity.TOP or Gravity.START
        minLines = 4
        setPadding(paddingLeft, ThemeUi.dp(activity, 8f), paddingRight, ThemeUi.dp(activity, 8f))
        layoutParams.height = -2
    }
    val result = ThemeUi.text(this, "", 12f, palette).apply { setTextIsSelectable(true) }
    val play = ThemeUi.button(this, palette, t("tools.tts.play")) {
        val uri = playUri ?: return@button
        runCatching {
            player?.release()
            player = android.media.MediaPlayer.create(activity, uri)?.apply {
                setOnCompletionListener { status.text = t("tools.tts.ready") }
                start()
            }
            status.text = t(if (player == null) "tools.tts.failed" else "tools.tts.playing")
        }.onFailure { status.text = t("tools.tts.failed") }
    }.apply { isEnabled = false }

    fun applyLanguage(): Boolean {
        val tts = engine ?: return false
        val resultCode = tts.setLanguage(language)
        if (resultCode == TextToSpeech.LANG_MISSING_DATA || resultCode == TextToSpeech.LANG_NOT_SUPPORTED) {
            status.text = t("tools.tts.unsupported")
            return false
        }
        return true
    }

    fun applySpeechRate() {
        engine?.setSpeechRate(speed)
        engine?.setPitch(pitch)
    }

    val languageButtons = mutableListOf<Pair<android.widget.Button, Locale>>()
    fun updateLanguageButtons() {
        languageButtons.forEach { (button, locale) ->
            button.tag = if (language == locale) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL
            ThemeUi.applyButton(button, palette)
        }
    }
    val chinese = ThemeUi.button(this, palette, t("tools.tts.chinese")) {
        language = Locale.SIMPLIFIED_CHINESE
        applyLanguage()
        updateLanguageButtons()
    }
    val english = ThemeUi.button(this, palette, t("tools.tts.english")) {
        language = Locale.US
        applyLanguage()
        updateLanguageButtons()
    }
    languageButtons += chinese to Locale.SIMPLIFIED_CHINESE
    languageButtons += english to Locale.US

    val speedLabel = ThemeUi.text(this, t("tools.tts.speed").format(speed), 12f, palette, role = ThemeUi.ROLE_SUB)
    val speedBar = SeekBar(this).apply {
        max = 150
        progress = 50
        ThemeUi.configureSeekBar(this, palette)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                speed = 0.5f + value / 100f
                speedLabel.text = t("tools.tts.speed").format(speed)
                applySpeechRate()
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
    }
    val pitchLabel = ThemeUi.text(this, t("tools.tts.pitch").format(pitch), 12f, palette, role = ThemeUi.ROLE_SUB)
    val pitchBar = SeekBar(this).apply {
        max = 150
        progress = 50
        ThemeUi.configureSeekBar(this, palette)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                pitch = 0.5f + value / 100f
                pitchLabel.text = t("tools.tts.pitch").format(pitch)
                applySpeechRate()
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
    }

    val preview = ThemeUi.button(this, palette, t("tools.tts.preview"), ThemeUi.ROLE_ACCENT_FILL) {
        val text = input.text.toString().trim()
        if (text.isEmpty()) { toast(t("tools.tts.empty")); return@button }
        if (!ready || !applyLanguage()) return@button
        applySpeechRate()
        val code = engine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "preview-${System.currentTimeMillis()}")
        status.text = t(if (code == TextToSpeech.SUCCESS) "tools.tts.speaking" else "tools.tts.speak_failed")
    }
    val save = ThemeUi.button(this, palette, t("tools.tts.save")) {
        val text = input.text.toString().trim()
        if (text.isEmpty()) { toast(t("tools.tts.empty")); return@button }
        if (!ready || saving || !applyLanguage()) return@button
        applySpeechRate()
        val id = "save-${System.currentTimeMillis()}"
        val cache = File(cacheDir, "tts-$id.wav")
        val name = "TTS_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.wav"
        saveId = id; saveCache = cache; saveName = name; saving = true
        val params = Bundle().apply { putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, id) }
        val code = engine?.synthesizeToFile(text, params, cache, id)
        if (code != TextToSpeech.SUCCESS) {
            saving = false
            cache.delete()
            status.text = t("tools.tts.failed")
        } else {
            status.text = t("tools.tts.synthesizing")
        }
        updateButtons()
    }
    val stop = ThemeUi.button(this, palette, t("tools.tts.stop")) {
        engine?.stop()
        player?.release(); player = null
        saving = false
        status.text = t("tools.tts.ready")
        updateButtons()
    }
    updateButtons = {
        val enabled = ready && !saving
        preview.isEnabled = enabled
        save.isEnabled = enabled
        stop.isEnabled = ready
        play.isEnabled = playUri != null
    }

    engine = TextToSpeech(this) { code ->
        main.post {
            if (closed) return@post
            ready = code == TextToSpeech.SUCCESS
            if (ready) {
                applyLanguage()
                status.text = t("tools.tts.ready")
            } else {
                status.text = t("tools.tts.unavailable")
            }
            updateButtons()
        }
    }
    engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            main.post { if (!closed && utteranceId == saveId) status.text = t("tools.tts.synthesizing") }
        }
        override fun onDone(utteranceId: String?) {
            main.post {
                if (closed || utteranceId != saveId) {
                    if (!closed && utteranceId?.startsWith("preview-") == true) status.text = t("tools.tts.ready")
                    return@post
                }
                val cache = saveCache
                val name = saveName
                saving = false
                if (cache == null || name == null || !cache.isFile) {
                    status.text = t("tools.tts.failed")
                    updateButtons()
                    return@post
                }
                runCatching { publishTtsFile(cache, name) }
                    .onSuccess { (uri, size, location) ->
                        playUri = uri
                        result.text = t("tools.tts.saved").format(location, Formatter.formatShortFileSize(activity, size))
                        status.text = t("tools.tts.ready")
                    }
                    .onFailure { status.text = "${t("tools.tts.failed")} ${it.message.orEmpty()}".trim() }
                cache.delete()
                updateButtons()
            }
        }
        override fun onError(utteranceId: String?) {
            main.post {
                if (closed) return@post
                saving = false
                status.text = t("tools.tts.failed")
                updateButtons()
            }
        }
        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            main.post {
                if (closed) return@post
                saving = false
                status.text = t("tools.tts.ready")
                updateButtons()
            }
        }
    })
    updateLanguageButtons()
    updateButtons()

    val content = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(status)
        addView(input, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.text(activity, t("tools.tts.language"), 12f, palette, bold = true))
        addView(ThemeUi.row(activity).apply {
            addView(chinese, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ThemeUi.dp(activity, 6f) })
            addView(english, LinearLayout.LayoutParams(0, -2, 1f))
        })
        addView(speedLabel)
        addView(speedBar, LinearLayout.LayoutParams(-1, -2))
        addView(pitchLabel)
        addView(pitchBar, LinearLayout.LayoutParams(-1, -2))
        addView(ThemeUi.row(activity).apply {
            addView(preview, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ThemeUi.dp(activity, 4f) })
            addView(save, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ThemeUi.dp(activity, 4f) })
            addView(stop, LinearLayout.LayoutParams(0, -2, 1f))
        })
        addView(ThemeUi.text(activity, t("tools.tts.result"), 14f, palette, bold = true))
        addView(result)
        addView(play)
    }
    return TtsTool(ScrollView(this).apply { addView(content) }, shutdown = {
        closed = true
        engine?.stop()
        engine?.shutdown()
        engine = null
        player?.release()
        player = null
        saveCache?.delete()
    })
}

private fun MainActivity.publishTtsFile(cache: File, name: String): Triple<Uri, Long, String> {
    if (Build.VERSION.SDK_INT >= 29) {
        val resolver = contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/8DTTS/")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = requireNotNull(resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)) {
            "Cannot create TTS file"
        }
        try {
            requireNotNull(resolver.openOutputStream(uri)).use { output ->
                cache.inputStream().use { it.copyTo(output) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            return Triple(uri, cache.length(), "Music/8DTTS/$name")
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }
    val directory = File(getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: filesDir, "8DTTS").apply { mkdirs() }
    val target = File(directory, name)
    cache.copyTo(target, overwrite = true)
    return Triple(Uri.fromFile(target), target.length(), target.absolutePath)
}

private fun MainActivity.ipLookupPanel(): WebView {
    val theme = if (dark) android.R.style.Theme_DeviceDefault else android.R.style.Theme_DeviceDefault_Light
    return WebView(ContextThemeWrapper(this, theme)).apply {
        setBackgroundColor(palette.surface)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        if (Build.VERSION.SDK_INT >= 33) settings.isAlgorithmicDarkeningAllowed = true
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                shouldOverrideUrlLoading(view, request.url.toString())

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                Uri.parse(url).let { it.scheme != "https" || it.host != "site.ip138.com" }
        }
    }
}

private fun MainActivity.replaceTextPanel(): ScrollView {
    val activity = this
    val source = ThemeUi.input(this, palette, t("tools.text")).apply {
        setSingleLine(false)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        gravity = Gravity.TOP or Gravity.START
        minLines = 4
        setPadding(paddingLeft, ThemeUi.dp(activity, 8f), paddingRight, ThemeUi.dp(activity, 8f))
        layoutParams.height = -2
    }
    val rules = mutableListOf<Pair<EditText, EditText>>()
    val ruleList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun addRule() {
        val find = ThemeUi.input(activity, palette, t("tools.find"))
        val replacement = ThemeUi.input(activity, palette, t("tools.replacement"))
        val rule = find to replacement
        val row = ThemeUi.row(activity)
        row.addView(find, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ThemeUi.dp(activity, 6f) })
        row.addView(replacement, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ThemeUi.dp(activity, 6f) })
        row.addView(ThemeUi.button(activity, palette, "×") {
            rules.remove(rule)
            ruleList.removeView(row)
            if (rules.isEmpty()) addRule()
        }.apply { contentDescription = t("remove") })
        rules.add(rule)
        ruleList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ThemeUi.dp(activity, 6f) })
    }
    addRule()
    val output = ThemeUi.text(this, "", 14f, palette).apply { setTextIsSelectable(true) }
    val copy = ThemeUi.button(this, palette, t("tools.copy")) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(t("tools.result"), output.text))
        if (Build.VERSION.SDK_INT < 33) toast(t("tools.copied"))
    }.apply { isEnabled = false }
    val actions = ThemeUi.row(this).apply {
        addView(ThemeUi.button(activity, palette, t("tools.rule.add")) { addRule() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ThemeUi.dp(activity, 6f) })
        addView(ThemeUi.button(activity, palette, t("tools.replace.all"), ThemeUi.ROLE_ACCENT_FILL) {
            val values = rules.map { (find, replacement) -> find.text.toString() to replacement.text.toString() }
                .filter { (find, _) -> find.isNotEmpty() }
            if (values.isEmpty()) {
                toast(t("tools.rule.empty"))
            } else {
                output.text = values.fold(source.text.toString()) { text, (find, replacement) -> text.replace(find, replacement) }
                copy.isEnabled = true
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }
    return ScrollView(this).apply {
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            addView(source)
            addView(ThemeUi.text(activity, t("tools.replace.order"), 12f, palette, role = ThemeUi.ROLE_SUB))
            addView(ruleList)
            addView(actions)
            addView(ThemeUi.text(activity, t("tools.result"), 14f, palette, bold = true))
            addView(output)
            addView(copy)
        })
    }
}
