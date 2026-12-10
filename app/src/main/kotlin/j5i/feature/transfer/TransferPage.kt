package j5i.spatial8d.feature.transfer

import android.Manifest
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import j5i.spatial8d.MainActivity
import j5i.spatial8d.data.MusicItem
import j5i.spatial8d.ui.AppLanguage
import j5i.spatial8d.ui.ThemeUi
import java.text.Collator
import java.util.Locale
import kotlin.concurrent.thread

internal class TransferPage(
    private val activity: MainActivity,
    private val initialShare: MusicItem? = null
) : LinearLayout(activity) {
    private enum class Mode { SEND, RECEIVE, SYNC }
    private enum class SongSort { TIME, NAME, ARTIST, DURATION, SIZE }

    private val modeButtons = mutableListOf<Button>()
    private val channelButtons = mutableListOf<Button>()
    private lateinit var statusView: TextView
    private lateinit var body: LinearLayout
    private lateinit var actionButton: Button
    private lateinit var fileButton: Button
    private lateinit var methodLabel: TextView
    private lateinit var methodRow: LinearLayout
    private val engine = TransferEngine(activity)
    private var mode: Mode? = null
    private var channel = 0
    private var targets = emptyList<TransferTarget>()
    private var selected: TransferTarget? = null
    private var receiving = false
    private var sending = false
    private var sharing = false
    private var sharingSetup = false
    private var pulling = false
    private var syncing = false
    private var pendingShareUris: List<Uri> = emptyList()
    private var searching = false
    private var searchToken = 0
    private var progress: TransferProgress? = null
    private var progressBar: ProgressBar? = null
    private var progressText: TextView? = null
    private var receiveStateView: TextView? = null
    var onClose: (() -> Unit)? = null

    init {
        orientation = VERTICAL
        ThemeUi.applyBackground(this, activity.palette)
        setPadding(
            ThemeUi.space(context, ThemeUi.PAGE_INSET),
            ThemeUi.space(context, 2f),
            ThemeUi.space(context, ThemeUi.PAGE_INSET),
            ThemeUi.space(context, 8f)
        )
        addView(ThemeUi.text(context, t("transfer.step.mode"), 12f, activity.palette, bold = true,
            role = ThemeUi.ROLE_ACCENT))
        addView(ThemeUi.row(context).apply {
            listOf("transfer.mode.send", "transfer.mode.receive", "transfer.mode.sync").forEachIndexed { index, key ->
                val button = ThemeUi.button(context, activity.palette, t(key), ThemeUi.ROLE_CONTROL, 52f).apply {
                    setOnClickListener { selectMode(Mode.values()[index]) }
                }
                modeButtons.add(button)
                addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (index > 0) marginStart = ThemeUi.dp(context, 8f)
                })
            }
        })
        methodLabel = ThemeUi.text(context, t("transfer.step.method"), 12f, activity.palette, bold = true,
            role = ThemeUi.ROLE_SUB).apply {
            setPadding(0, ThemeUi.dp(context, 10f), 0, ThemeUi.dp(context, 4f))
        }
        addView(methodLabel)
        methodRow = ThemeUi.row(context).apply {
            listOf("transfer.channel.wifi", "transfer.bluetooth").forEachIndexed { index, key ->
                val button = ThemeUi.button(context, activity.palette, t(key), ThemeUi.ROLE_CONTROL, 42f).apply {
                    setOnClickListener { selectChannel(index) }
                }
                channelButtons.add(button)
                addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (index > 0) marginStart = ThemeUi.dp(context, 6f)
                })
            }
        }
        addView(methodRow)
        statusView = ThemeUi.text(context, "", 11f, activity.palette, role = ThemeUi.ROLE_SUB).apply {
            gravity = Gravity.TOP
            minHeight = ThemeUi.dp(context, 34f)
            setPadding(0, ThemeUi.dp(context, 6f), 0, ThemeUi.dp(context, 2f))
        }
        addView(statusView)
        body = LinearLayout(context).apply { orientation = VERTICAL }
        addView(ScrollView(context).apply {
            isFillViewport = true
            addView(body, ViewGroup.LayoutParams(-1, -2))
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        fileButton = ThemeUi.button(context, activity.palette, t("transfer.send.files"),
            ThemeUi.ROLE_CONTROL, 44f).apply {
            setOnClickListener { sendFiles() }
        }
        addView(fileButton, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = ThemeUi.dp(context, 6f)
        })
        actionButton = ThemeUi.button(context, activity.palette, "", ThemeUi.ROLE_ACCENT_FILL, 50f).apply {
            setOnClickListener { primaryAction() }
        }
        addView(actionButton, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = ThemeUi.dp(context, 6f)
        })
        addView(ThemeUi.button(context, activity.palette, t("close"), ThemeUi.ROLE_SURFACE_ALT, 44f).apply {
            setOnClickListener { closePage() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 6f) })

        engine.onStatus = ::updateStatus
        engine.onProgress = { value ->
            progress = value
            updateProgressViews()
        }
        engine.onRecord = { record ->
            activity.transferHistory.add(0, record)
            while (activity.transferHistory.size > 40) activity.transferHistory.removeAt(activity.transferHistory.lastIndex)
            if (isAttachedToWindow) {
                renderBody()
                updateProgressViews()
            }
        }
        engine.onLibraryChanged = { activity.scheduleTransferRescan() }
        engine.onPullFinished = { success ->
            if (isAttachedToWindow) {
                pulling = false
                progress = null
                renderBody()
                updatePrimaryButton()
                if (success) updateStatus(t("transfer.receive.pull_done"))
            }
        }
        engine.onSyncFinished = { result ->
            if (isAttachedToWindow) {
                syncing = false
                progress = null
                renderBody()
                updatePrimaryButton()
                if (result.success) {
                    updateStatus(
                        if (result.pushed == 0 && result.pulled == 0) t("transfer.sync.equal")
                        else t("transfer.sync.done").format(result.pushed, result.pulled)
                    )
                } else {
                    updateStatus(t("transfer.sync.failed").format(result.error.orEmpty()), true)
                }
            }
        }
        engine.onDiscovered = { found ->
            targets = (targets + found).distinctBy { it.address }
            if (selected != null && targets.none { it.address == selected?.address }) selected = null
            if (found.isNotEmpty()) searching = false
            if (mode == Mode.SEND || mode == Mode.SYNC) {
                renderBody()
                updatePrimaryButton()
            }
        }
        val pending = activity.pendingTransferAddress.trim()
        var pendingPull: String? = null
        if (pending.isNotBlank()) {
            activity.pendingTransferAddress = ""
            mode = Mode.RECEIVE
            pendingPull = pending
        } else if (initialShare != null) {
            mode = Mode.SEND
            channel = when {
                engine.hasWifiConnection() -> 0
                engine.bluetoothEnabled() -> 1
                else -> 0
            }
            pendingShareUris = listOf(Uri.parse(initialShare.uri))
        }
        applyModeStyle()
        applyChannelStyle()
        val chosen = mode != null
        methodLabel.visibility = if (chosen) View.VISIBLE else View.GONE
        methodRow.visibility = if (chosen) View.VISIBLE else View.GONE
        renderBody()
        updatePrimaryButton()
        if (mode == Mode.SEND && initialShare != null) {
            val uris = pendingShareUris
            if (engine.hasWifiConnection()) {
                channel = 0
                applyChannelStyle()
                beginShare(uris)
            } else if (engine.bluetoothEnabled()) {
                channel = 1
                applyChannelStyle()
                loadBluetoothTargets()
                renderBody()
                updatePrimaryButton()
                updateStatus(t("transfer.share.bluetooth.pending"))
            } else {
                renderBody()
                updatePrimaryButton()
                updateStatus(t("transfer.share.no_channel"), true)
            }
        } else if (mode == Mode.SEND) {
            updateStatus(t("transfer.mode.send.hint"))
            startDiscovery()
        } else if (pendingPull != null) {
            val url = pendingPull!!
            startReceive()
            updateStatus(t("transfer.receive.pulling"))
            post { beginPull(url) }
        } else {
            updateStatus(t("transfer.step.choose"))
        }
    }

    fun shutdown() {
        engine.stopReceiver()
        engine.stopDiscovery()
        engine.stopShare()
        engine.stopSync()
        engine.localSongProvider = null
        activity.onTransferFilesPicked = null
        activity.onTransferAddressScanned = null
        activity.onTransferPermissionsGranted = null
        receiving = false
        sending = false
        sharing = false
        sharingSetup = false
        pulling = false
        syncing = false
        keepScreenOn = false
        pendingShareUris = emptyList()
        progress = null
    }

    override fun onDetachedFromWindow() {
        shutdown()
        super.onDetachedFromWindow()
    }

    private fun t(key: String) = AppLanguage.text(context, key)

    private fun selectMode(next: Mode) {
        if (sending || syncing || mode == next) return
        mode = next
        keepScreenOn = next == Mode.SYNC
        methodLabel.visibility = View.VISIBLE
        methodRow.visibility = View.VISIBLE
        engine.stopShare()
        engine.stopSync()
        engine.localSongProvider = null
        sharing = false
        sharingSetup = false
        pulling = false
        syncing = false
        pendingShareUris = emptyList()
        progress = null
        selected = null
        targets = emptyList()
        applyModeStyle()
        applyChannelStyle()
        if (next == Mode.SYNC) {
            stopReceive()
            channel = 0
            applyChannelStyle()
            methodLabel.visibility = View.GONE
            methodRow.visibility = View.GONE
            engine.localSongProvider = {
                j5i.spatial8d.data.MusicStore(activity).library(Int.MAX_VALUE)
                    .filter { isLocalAudio(it.uri) }.map {
                        val uri = Uri.parse(it.uri)
                        SyncSong(if (uri.scheme == null) Uri.fromFile(java.io.File(it.uri)) else uri)
                    }
            }
            startReceive()
            startDiscovery()
            updateStatus(t("transfer.sync.hint"))
        } else if (next == Mode.SEND) {
            stopReceive()
            if (channel == 0) {
                startDiscovery()
            } else {
                loadBluetoothTargets()
                renderBody()
            }
            updateStatus(t("transfer.mode.send.hint"))
        } else {
            engine.stopDiscovery()
            searching = false
            startReceive()
            renderBody()
            updateStatus(t("transfer.mode.receive.hint"))
        }
        renderBody()
        updatePrimaryButton()
    }

    private fun selectChannel(index: Int) {
        if (channel == index || syncing) return
        channel = index
        selected = null
        targets = emptyList()
        engine.stopShare()
        engine.stopSync()
        sharing = false
        sharingSetup = false
        pulling = false
        syncing = false
        pendingShareUris = emptyList()
        progress = null
        applyChannelStyle()
        if (mode == Mode.RECEIVE) {
            if (index == 1) {
                if (engine.hasBluetoothPermission()) engine.startBluetoothReceiver() else requestPermissions()
            } else {
                engine.stopBluetoothReceiver()
            }
            updateStatus(t(if (index == 1) "transfer.status.bluetooth" else "transfer.status.wifi"))
        } else if (index == 0) {
            startDiscovery()
        } else {
            engine.stopDiscovery()
            searching = false
            loadBluetoothTargets()
        }
        renderBody()
        updatePrimaryButton()
    }

    private fun startReceive() {
        if (!receiving) {
            receiving = true
            engine.startReceiver()
        }
        if (channel == 1) {
            if (engine.hasBluetoothPermission()) engine.startBluetoothReceiver() else requestPermissions()
        }
        updatePrimaryButton()
    }

    private fun stopReceive() {
        if (!receiving) return
        receiving = false
        progress = null
        engine.stopReceiver()
        updatePrimaryButton()
    }

    private fun primaryAction() {
        when {
            mode == null -> Unit
            mode == Mode.SYNC -> if (selected == null) scanSyncTarget() else beginSync()
            mode == Mode.SEND && sharing -> stopShare()
            mode == Mode.SEND && channel == 1 && pendingShareUris.isNotEmpty() && selected == null -> {
                loadBluetoothTargets()
                renderBody()
                updatePrimaryButton()
                updateStatus(t("transfer.share.bluetooth.pending"))
            }
            mode == Mode.SEND -> pickSongs(selected)
            mode == Mode.RECEIVE && channel == 0 -> scanSender()
            receiving -> {
                stopReceive()
                renderBody()
                updateStatus(t("transfer.status.stopped"))
            }
            else -> {
                startReceive()
                renderBody()
                updateStatus(t("transfer.status.receiving"))
            }
        }
    }

    private fun stopShare() {
        sharing = false
        sharingSetup = false
        engine.stopShare()
        progress = null
        renderBody()
        updatePrimaryButton()
        updateStatus(t("transfer.status.stopped"))
    }

    private fun pickSongs(target: TransferTarget?) {
        if (sending || syncing) return
        val localSongs = activity.songs.filter { isLocalAudio(it.uri) }
        if (localSongs.isEmpty()) return updateStatus(t("transfer.songs.empty"), true)
        val chosen = linkedSetOf<Long>()
        val list = LinearLayout(activity).apply { orientation = VERTICAL }
        val listScroll = ScrollView(activity).apply {
            isFillViewport = true
            addView(list, ViewGroup.LayoutParams(-1, -2))
        }
        var songSort = SongSort.values().getOrElse(
            activity.preferences.getInt("transferSongSort", SongSort.TIME.ordinal)
        ) { SongSort.TIME }
        var ascending = activity.preferences.getBoolean("transferSongAscending", false)
        lateinit var confirm: Button
        lateinit var dialog: Dialog
        val search = ThemeUi.input(activity, activity.palette, t("transfer.songs.search"))
        val sortButton = ThemeUi.button(activity, activity.palette, "", ThemeUi.ROLE_CONTROL, 40f)
        val orderButton = ThemeUi.button(activity, activity.palette, "", ThemeUi.ROLE_CONTROL, 40f)

        fun updateConfirm() {
            confirm.text = t("transfer.songs.confirm").format(chosen.size)
            confirm.tag = if (chosen.isEmpty()) ThemeUi.ROLE_CONTROL else ThemeUi.ROLE_ACCENT_FILL
            ThemeUi.applyButton(confirm, activity.palette)
        }

        fun updateSortButtons() {
            sortButton.text = "${songSortLabel(songSort)} ${if (ascending) "↑" else "↓"}"
            orderButton.text = if (ascending) "↑" else "↓"
            orderButton.contentDescription = t(if (ascending) "sort.ascending" else "sort.descending")
        }

        fun persistSort() {
            activity.preferences.edit()
                .putInt("transferSongSort", songSort.ordinal)
                .putBoolean("transferSongAscending", ascending)
                .apply()
        }

        fun sortedSongs(): List<MusicItem> = sortSongs(localSongs, songSort, ascending)

        fun render(filter: String) {
            list.removeAllViews()
            val query = filter.trim()
            val visible = sortedSongs().asSequence()
                .filter { query.isEmpty() || it.name.contains(query, true) || it.artist.contains(query, true) }
                .take(300)
                .toList()
            if (visible.isEmpty()) {
                list.addView(ThemeUi.text(activity, t("transfer.songs.empty"), 11f, activity.palette,
                    role = ThemeUi.ROLE_SUB))
                return
            }
            visible.forEach { song ->
                val button = ThemeUi.button(
                    activity,
                    activity.palette,
                    songLabel(song.name, song.artist, song.size, chosen.contains(song.id)),
                    if (chosen.contains(song.id)) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL,
                    52f
                ).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setOnClickListener {
                        if (!chosen.add(song.id)) chosen.remove(song.id)
                        text = songLabel(song.name, song.artist, song.size, chosen.contains(song.id))
                        tag = if (chosen.contains(song.id)) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL
                        ThemeUi.applyButton(this, activity.palette)
                        updateConfirm()
                    }
                }
                list.addView(button, LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = ThemeUi.dp(activity, 4f)
                })
            }
        }

        fun openSort() {
            lateinit var sheet: Dialog
            val options = listOf(
                SongSort.TIME to "transfer.songs.sort.time",
                SongSort.NAME to "sort.name",
                SongSort.ARTIST to "sort.artist",
                SongSort.DURATION to "sort.duration",
                SongSort.SIZE to "sort.size"
            )
            sheet = ThemeUi.showSheet(activity, activity.palette, t("transfer.songs.sort")) {
                options.forEach { (option, key) ->
                    addView(ThemeUi.button(
                        activity,
                        activity.palette,
                        t(key),
                        if (songSort == option) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL,
                        44f
                    ).apply {
                        setOnClickListener {
                            songSort = option
                            persistSort()
                            updateSortButtons()
                            render(search.text?.toString().orEmpty())
                            sheet.dismiss()
                        }
                    })
                }
                addView(ThemeUi.button(
                    activity,
                    activity.palette,
                    t(if (ascending) "sort.ascending" else "sort.descending"),
                    ThemeUi.ROLE_CONTROL,
                    44f
                ).apply {
                    setOnClickListener {
                        ascending = !ascending
                        persistSort()
                        updateSortButtons()
                        render(search.text?.toString().orEmpty())
                        sheet.dismiss()
                    }
                })
            }
            sheet.show()
        }

        sortButton.setOnClickListener { openSort() }
        orderButton.setOnClickListener {
            ascending = !ascending
            persistSort()
            updateSortButtons()
            render(search.text?.toString().orEmpty())
        }
        updateSortButtons()
        val root = LinearLayout(activity).apply {
            orientation = VERTICAL
            addView(ThemeUi.text(activity, t("transfer.songs.hint"), 11f, activity.palette,
                role = ThemeUi.ROLE_SUB))
            addView(search, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = ThemeUi.dp(activity, 6f)
            })
            addView(ThemeUi.row(activity).apply {
                addView(sortButton, LinearLayout.LayoutParams(0, -2, 1f))
                addView(orderButton, LinearLayout.LayoutParams(ThemeUi.dp(activity, 64f), -2).apply {
                    marginStart = ThemeUi.dp(activity, 6f)
                })
            }, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = ThemeUi.dp(activity, 6f)
            })
            addView(listScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply {
                topMargin = ThemeUi.dp(activity, 4f)
            })
            confirm = ThemeUi.button(activity, activity.palette, "", ThemeUi.ROLE_CONTROL, 48f)
            addView(confirm, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = ThemeUi.dp(activity, 8f)
            })
        }
        dialog = ThemeUi.showSheet(
            activity,
            activity.palette,
            t("transfer.songs.title"),
            fullHeight = true,
            scrollable = false
        ) {
            addView(root, ViewGroup.LayoutParams(-1, -1))
        }
        search.doAfterTextChanged { render(it?.toString().orEmpty()) }
        confirm.setOnClickListener {
            if (chosen.isEmpty()) return@setOnClickListener
            val uris = sortedSongs().filter { chosen.contains(it.id) }.map { Uri.parse(it.uri) }
            dialog.dismiss()
            if (target == null) beginShare(uris) else beginSend(target, uris)
        }
        render("")
        updateConfirm()
        dialog.show()
    }

    private fun sendFiles() {
        if (sending || syncing) return
        val target = selected ?: return updateStatus(t("transfer.validation.no_device"), true)
        activity.onTransferFilesPicked = { uris ->
            activity.onTransferFilesPicked = null
            if (isAttachedToWindow) beginSend(target, uris)
        }
        updateStatus(t("transfer.pick.hint"))
        activity.openTransferFiles.launch(arrayOf("*/*"))
    }

    private fun beginSend(target: TransferTarget, uris: List<android.net.Uri>) {
        if (syncing) return
        if (uris.isEmpty()) return updateStatus(t("transfer.no_files"), true)
        sending = true
        progress = null
        renderBody()
        val label = if (target.bluetooth) t("transfer.bluetooth") else t("transfer.channel.wifi")
        updateStatus(t("transfer.sending").format(uris.size) + " · " + label)
        thread(name = "8d-transfer-send") {
            val result = runCatching {
                if (target.bluetooth) engine.sendBluetooth(target, uris) else engine.sendHttp(target, uris)
            }
            post {
                sending = false
                progress = null
                renderBody()
                updatePrimaryButton()
                result.onSuccess { updateStatus(t("transfer.sent").format(uris.size)) }
                    .onFailure { updateStatus(t("transfer.error").format(it.message.orEmpty()), true) }
            }
        }
    }

    private fun beginShare(uris: List<android.net.Uri>) {
        if (syncing) return
        if (uris.isEmpty()) return updateStatus(t("transfer.no_files"), true)
        if (channel == 1) {
            pendingShareUris = uris
            loadBluetoothTargets()
            renderBody()
            updatePrimaryButton()
            updateStatus(t("transfer.share.bluetooth.pending"))
            return
        }
        sharing = true
        pendingShareUris = emptyList()
        progress = null
        renderBody()
        updatePrimaryButton()
        updateStatus(t("transfer.share.waiting").format(engine.shareUrl()))
        engine.startShare(uris)
    }

    private fun startDiscovery() {
        if (channel != 0) return
        searching = true
        val token = ++searchToken
        engine.discoverWifi()
        updateStatus(t("transfer.status.discovering"))
        renderBody()
        postDelayed({
            if (token == searchToken && searching) {
                searching = false
                if ((mode == Mode.SEND || mode == Mode.SYNC) && channel == 0) renderBody()
            }
        }, 8000)
    }

    private fun loadBluetoothTargets() {
        if (!engine.hasBluetoothPermission()) {
            targets = emptyList()
            selected = null
            requestPermissions()
            updateStatus(t("transfer.permission.needed"), true)
            return
        }
        targets = engine.bluetoothDevices()
        selected = null
        updateStatus(
            if (targets.isEmpty()) t("transfer.devices.empty")
            else t("transfer.devices.found").format(targets.size)
        )
    }

    private fun renderBody() {
        body.removeAllViews()
        progressBar = null
        progressText = null
        receiveStateView = null
        val currentMode = mode
        if (currentMode == null) {
            body.addView(ThemeUi.card(context, activity.palette) {
                addView(ThemeUi.text(context, t("transfer.step.choose"), 13f, activity.palette,
                    bold = true, role = ThemeUi.ROLE_ACCENT))
                addView(ThemeUi.text(context, t("transfer.mode.choose.hint"), 11f, activity.palette,
                    role = ThemeUi.ROLE_SUB).apply {
                    setPadding(0, ThemeUi.dp(context, 5f), 0, 0)
                })
            })
            return
        }
        body.addView(ThemeUi.text(
            context,
            t(when (currentMode) {
                Mode.SEND -> "transfer.mode.send.hint"
                Mode.RECEIVE -> "transfer.mode.receive.hint"
                Mode.SYNC -> "transfer.sync.hint"
            }),
            11f,
            activity.palette,
            role = ThemeUi.ROLE_SUB
        ).apply {
            setPadding(0, ThemeUi.dp(context, 4f), 0, ThemeUi.dp(context, 2f))
        })
        if (currentMode == Mode.SYNC) addSyncAddressCard()
        if (currentMode == Mode.RECEIVE) renderReceive() else renderSend()
    }

    private fun renderSend() {
        if (sending) addProgressCard(t("transfer.progress.title.send"))
        if (sharing) addShareQrCard()
        if (syncing) addProgressCard(t("transfer.sync.progress"))
        body.addView(ThemeUi.card(context, activity.palette) {
            addView(ThemeUi.text(context, t(if (mode == Mode.SYNC) "transfer.sync.select" else "transfer.step.device"), 13f, activity.palette, bold = true,
                role = ThemeUi.ROLE_ACCENT))
            if (mode != Mode.SYNC) addView(ThemeUi.button(
                context,
                activity.palette,
                t("transfer.share.action"),
                ThemeUi.ROLE_ACCENT_FILL,
                46f
            ).apply {
                setOnClickListener { pickSongs(null) }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 6f) })
            if (channel == 0 && mode != Mode.SYNC) addView(ThemeUi.button(context, activity.palette,
                t("transfer.setup.action"), ThemeUi.ROLE_CONTROL, 44f).apply {
                setOnClickListener {
                    engine.stopShare()
                    sharing = true
                    sharingSetup = true
                    progress = null
                    engine.startShare(emptyList(), includeSetup = true)
                    renderBody()
                    updatePrimaryButton()
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 6f) })
            addView(ThemeUi.text(context, t("transfer.devices.hint"), 11f, activity.palette,
                role = ThemeUi.ROLE_SUB).apply {
                setPadding(0, ThemeUi.dp(context, 3f), 0, 0)
            })
            if (targets.isEmpty()) {
                addView(ThemeUi.text(
                    context,
                    if (searching) t("transfer.devices.searching") else t("transfer.devices.empty"),
                    12f,
                    activity.palette,
                    role = ThemeUi.ROLE_SUB
                ).apply {
                    setPadding(0, ThemeUi.dp(context, 10f), 0, 0)
                })
            }
            targets.forEach { target ->
                val isSelected = selected?.address == target.address
                addView(ThemeUi.button(
                    context,
                    activity.palette,
                    t(if (isSelected) "transfer.device.selected" else "transfer.device.unselected")
                        .format(target.name) + "\n" + targetAddress(target),
                    if (isSelected) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL,
                    52f
                ).apply {
                    isEnabled = !syncing
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setOnClickListener {
                        selected = target
                        val pending = pendingShareUris
                        if (pending.isNotEmpty()) {
                            pendingShareUris = emptyList()
                            beginSend(target, pending)
                        } else {
                            updateStatus(t("transfer.status.selected").format(target.name))
                            renderBody()
                            updatePrimaryButton()
                        }
                    }
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 6f) })
            }
            if (channel == 0) {
                addView(ThemeUi.button(
                    context,
                    activity.palette,
                    if (searching) t("transfer.devices.searching") else t("transfer.send.search"),
                    ThemeUi.ROLE_CONTROL,
                    44f
                ).apply {
                    setOnClickListener { startDiscovery() }
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 8f) })
            } else {
                addView(ThemeUi.button(
                    context,
                    activity.palette,
                    t("transfer.send.search.bluetooth"),
                    ThemeUi.ROLE_CONTROL,
                    44f
                ).apply {
                    setOnClickListener {
                        loadBluetoothTargets()
                        renderBody()
                        updatePrimaryButton()
                    }
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 8f) })
            }
        })
        if (channel == 0) {
            addManualAddressCard()
        }
        addHistoryCard()
        addPermissionCard()
    }

    private fun addShareQrCard() {
        val url = if (sharingSetup) engine.installUrl() else engine.shareUrl()
        body.addView(ThemeUi.card(context, activity.palette) {
            addView(ThemeUi.row(context).apply {
                addView(ThemeUi.text(context, t("transfer.share.qr.title"), 13f, activity.palette,
                    bold = true, role = ThemeUi.ROLE_ACCENT), LinearLayout.LayoutParams(0, -2, 1f))
                addView(ThemeUi.button(context, activity.palette, t("transfer.copy_address"),
                    ThemeUi.ROLE_CONTROL, 34f).apply {
                    setOnClickListener {
                        val manager = context.getSystemService(ClipboardManager::class.java)
                        manager?.setPrimaryClip(ClipData.newPlainText(t("transfer.address"), url))
                        updateStatus(t("transfer.address.copied"))
                    }
                }, LinearLayout.LayoutParams(-2, -2))
            })
            addView(ThemeUi.text(context, url, 12f, activity.palette, role = ThemeUi.ROLE_ACCENT).apply {
                setTextIsSelectable(true)
                setPadding(0, ThemeUi.dp(context, 4f), 0, 0)
            })
            addView(ImageView(context).apply {
                setImageBitmap(engine.qrBitmap(url, ThemeUi.dp(context, 190f).coerceAtLeast(1)))
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(Color.WHITE)
                setPadding(
                    ThemeUi.dp(context, 8f), ThemeUi.dp(context, 8f),
                    ThemeUi.dp(context, 8f), ThemeUi.dp(context, 8f)
                )
            }, LinearLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = ThemeUi.dp(context, 8f)
            })
            addView(ThemeUi.text(context, t(if (sharingSetup) "transfer.setup.hint" else "transfer.share.qr_hint"), 10f, activity.palette,
                role = ThemeUi.ROLE_SUB).apply {
                setPadding(0, ThemeUi.dp(context, 6f), 0, 0)
            })
            addView(ThemeUi.button(context, activity.palette, t("transfer.share.stop"),
                ThemeUi.ROLE_CONTROL, 42f).apply {
                setOnClickListener { stopShare() }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 8f) })
        })
    }

    private fun renderReceive() {
        body.addView(ThemeUi.card(context, activity.palette) {
            addView(ThemeUi.text(context, t("transfer.step.receive"), 13f, activity.palette, bold = true,
                role = ThemeUi.ROLE_ACCENT))
            val headline = when {
                pulling -> t("transfer.receive.pulling")
                progress != null -> t("transfer.receive.receiving")
                receiving -> t("transfer.receive.waiting")
                else -> t("transfer.receive.idle")
            }
            val state = ThemeUi.text(context, headline, 13f, activity.palette, bold = true,
                role = if (receiving || pulling) ThemeUi.ROLE_ACCENT else ThemeUi.ROLE_TEXT).apply {
                setPadding(0, ThemeUi.dp(context, 4f), 0, 0)
            }
            receiveStateView = state
            addView(state)
            if (channel == 0) {
                addView(ThemeUi.button(
                    context,
                    activity.palette,
                    t("transfer.receive.scan_sender"),
                    ThemeUi.ROLE_ACCENT_FILL,
                    48f
                ).apply {
                    isEnabled = !pulling
                    setOnClickListener { scanSender() }
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 10f) })
                addView(ThemeUi.text(context, t("transfer.receive.scan_hint"), 10f, activity.palette,
                    role = ThemeUi.ROLE_SUB).apply {
                    setPadding(0, ThemeUi.dp(context, 6f), 0, 0)
                })
            }
            addView(ThemeUi.text(context, t("transfer.receive.keep_open"), 10f, activity.palette,
                role = ThemeUi.ROLE_SUB).apply {
                setPadding(0, ThemeUi.dp(context, 8f), 0, 0)
            })
            addView(ThemeUi.text(context, t("transfer.hotspot.hint"), 10f, activity.palette,
                role = ThemeUi.ROLE_SUB).apply {
                setPadding(0, ThemeUi.dp(context, 4f), 0, 0)
                setOnClickListener {
                    runCatching {
                        activity.startActivity(android.content.Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
            })
        })
        if (channel == 0) addPullAddressCard()
        if (receiving || pulling) addProgressCard(t("transfer.progress.title.receive"))
        addHistoryCard()
        if (channel == 1) {
            body.addView(ThemeUi.text(context, t("transfer.permission.bluetooth"), 10f, activity.palette,
                role = ThemeUi.ROLE_SUB).apply {
                setPadding(ThemeUi.dp(context, 12f), ThemeUi.dp(context, 4f), ThemeUi.dp(context, 12f), 0)
            })
        }
    }

    private fun addPullAddressCard() {
        body.addView(ThemeUi.card(context, activity.palette) {
            addView(ThemeUi.text(context, t("transfer.receive.manual"), 13f, activity.palette,
                bold = true))
            addView(ThemeUi.text(context, t("transfer.receive.manual.hint"), 10f, activity.palette,
                role = ThemeUi.ROLE_SUB).apply {
                setPadding(0, ThemeUi.dp(context, 4f), 0, ThemeUi.dp(context, 6f))
            })
            val input = ThemeUi.input(context, activity.palette, t("transfer.receive.manual.hint"))
            addView(ThemeUi.row(context).apply {
                addView(input, LinearLayout.LayoutParams(0, -2, 1f))
                addView(ThemeUi.button(context, activity.palette, t("transfer.receive.connect"),
                    ThemeUi.ROLE_CONTROL, 44f).apply {
                    isEnabled = !pulling
                    setOnClickListener { beginPull(input.text.toString()) }
                }, LinearLayout.LayoutParams(-2, -2).apply {
                    marginStart = ThemeUi.dp(context, 8f)
                })
            })
        })
    }

    private fun addManualAddressCard() {
        body.addView(ThemeUi.card(context, activity.palette) {
            addView(ThemeUi.text(context, t("transfer.manual.title"), 13f, activity.palette, bold = true))
            addView(ThemeUi.text(context, t("transfer.manual.hint"), 10f, activity.palette,
                role = ThemeUi.ROLE_SUB).apply {
                setPadding(0, ThemeUi.dp(context, 4f), 0, ThemeUi.dp(context, 6f))
            })
            val input = ThemeUi.input(context, activity.palette, t("transfer.manual.hint"))
            addView(ThemeUi.row(context).apply {
                addView(input, LinearLayout.LayoutParams(0, -2, 1f))
                addView(ThemeUi.button(context, activity.palette, t("transfer.manual.add"),
                    ThemeUi.ROLE_CONTROL, 44f).apply {
                    setOnClickListener {
                        val target = engine.addManualAddress(input.text.toString())
                        if (target == null) {
                            updateStatus(t("transfer.manual.invalid"), true)
                        } else {
                            selected = target
                            if (targets.none { it.address == target.address }) targets = targets + target
                            input.setText("")
                            updateStatus(t("transfer.status.selected").format(target.name))
                            renderBody()
                            updatePrimaryButton()
                        }
                    }
                }, LinearLayout.LayoutParams(-2, -2).apply {
                    marginStart = ThemeUi.dp(context, 8f)
                })
            })
        })
    }

    private fun addHistoryCard() {
        body.addView(ThemeUi.card(context, activity.palette) {
            addView(ThemeUi.row(context).apply {
                addView(ThemeUi.text(context, t("transfer.history.title"), 13f, activity.palette,
                    bold = true), LinearLayout.LayoutParams(0, -2, 1f))
                if (activity.transferHistory.isNotEmpty()) {
                    addView(ThemeUi.button(context, activity.palette, t("transfer.history.clear"),
                        ThemeUi.ROLE_CONTROL, 34f).apply {
                        setOnClickListener {
                            activity.transferHistory.clear()
                            renderBody()
                        }
                    }, LinearLayout.LayoutParams(-2, -2))
                }
            })
            if (activity.transferHistory.isEmpty()) {
                addView(ThemeUi.text(context, t("transfer.history.empty"), 11f, activity.palette,
                    role = ThemeUi.ROLE_SUB).apply {
                    setPadding(0, ThemeUi.dp(context, 6f), 0, 0)
                })
                return@card
            }
            activity.transferHistory.take(12).forEach { record ->
                val sent = record.direction == TransferDirection.SEND
                addView(ThemeUi.row(context).apply {
                    addView(ThemeUi.text(context, if (sent) "↑" else "↓", 12f, activity.palette,
                        bold = true, role = ThemeUi.ROLE_ACCENT),
                        LinearLayout.LayoutParams(ThemeUi.dp(context, 18f), -2))
                    addView(ThemeUi.text(context, record.fileName, 11f, activity.palette).apply {
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 7f) })
                addView(ThemeUi.text(
                    context,
                    t("transfer.history.meta").format(
                        formatBytes(record.bytes),
                        formatSpeed(record.bytesPerSecond),
                        formatDuration(record.durationMs)
                    ),
                    9f,
                    activity.palette,
                    role = ThemeUi.ROLE_SUB
                ).apply {
                    setPadding(ThemeUi.dp(context, 18f), 0, 0, 0)
                })
            }
        })
    }

    private fun addProgressCard(title: String) {
        body.addView(ThemeUi.card(context, activity.palette) {
            addView(ThemeUi.text(context, title, 13f, activity.palette, bold = true))
            val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000
                isIndeterminate = true
                progressTintList = ColorStateList.valueOf(activity.palette.accent)
                progressBackgroundTintList = ColorStateList.valueOf(activity.palette.control)
            }
            addView(bar, LinearLayout.LayoutParams(-1, ThemeUi.dp(context, 8f)).apply {
                topMargin = ThemeUi.dp(context, 10f)
            })
            val label = ThemeUi.text(context, progressLabel(), 11f, activity.palette,
                role = ThemeUi.ROLE_SUB)
            addView(label, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 6f) })
            progressBar = bar
            progressText = label
        })
        updateProgressViews()
    }

    private fun addPermissionCard() {
        val hint = t(when (channel) {
            0 -> "transfer.permission.wifi"
            else -> "transfer.permission.bluetooth"
        })
        body.addView(ThemeUi.card(context, activity.palette) {
            addView(ThemeUi.text(context, t("info.privacy"), 12f, activity.palette, bold = true,
                role = ThemeUi.ROLE_ACCENT))
            addView(ThemeUi.text(context, hint, 11f, activity.palette, role = ThemeUi.ROLE_SUB).apply {
                gravity = Gravity.TOP
                setPadding(0, ThemeUi.dp(context, 4f), 0, 0)
            })
            if (channel == 1 && !engine.hasBluetoothPermission()) {
                addView(ThemeUi.button(context, activity.palette, t("transfer.permission.grant"),
                    ThemeUi.ROLE_CONTROL, 44f).apply {
                    setOnClickListener { requestPermissions() }
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 8f) })
            }
        })
    }

    private fun updateProgressViews() {
        receiveStateView?.text = when {
            pulling -> t("transfer.receive.pulling")
            progress != null -> t("transfer.receive.receiving")
            receiving -> t("transfer.receive.waiting")
            else -> t("transfer.receive.idle")
        }
        val bar = progressBar ?: return
        val fraction = progress?.fraction
        if (fraction == null) {
            if (!bar.isIndeterminate) bar.isIndeterminate = true
        } else {
            if (bar.isIndeterminate) bar.isIndeterminate = false
            bar.progress = (fraction * 1000).toInt().coerceIn(0, 1000)
        }
        progressText?.text = progressLabel()
    }

    private fun progressLabel(): String {
        val value = progress ?: return if (syncing) t("transfer.sync.lookup") else if (sending) t("transfer.progress.connecting")
        else t("transfer.receive.waiting")
        val total = value.totalBytes
        return when (value.direction) {
            TransferDirection.SEND -> if (total > 0) {
                t("transfer.progress.sending").format(value.fileName, formatBytes(value.bytes), formatBytes(total))
            } else {
                t("transfer.progress.bytes").format(formatBytes(value.bytes))
            }
            TransferDirection.RECEIVE -> if (total > 0) {
                t("transfer.progress.receiving").format(value.fileName, formatBytes(value.bytes), formatBytes(total))
            } else {
                t("transfer.progress.bytes").format(formatBytes(value.bytes))
            }
        }
    }

    private fun updatePrimaryButton() {
        if (mode == null) {
            fileButton.visibility = View.GONE
            actionButton.visibility = View.GONE
            return
        }
        actionButton.visibility = View.VISIBLE
        actionButton.isEnabled = !sending && !pulling && !syncing
        fileButton.visibility = if (mode == Mode.SEND) VISIBLE else GONE
        fileButton.isEnabled = !sending && !syncing
        actionButton.text = when {
            syncing -> t("transfer.sync.running")
            mode == Mode.SYNC && selected == null -> t("transfer.sync.scan")
            mode == Mode.SYNC -> t("transfer.sync.action")
            mode == Mode.SEND && sharing -> t("transfer.share.stop")
            mode == Mode.SEND && channel == 1 && selected == null && pendingShareUris.isNotEmpty() ->
                t("transfer.share.bluetooth.action")
            mode == Mode.SEND && selected == null -> t("transfer.share.action")
            mode == Mode.SEND -> t("transfer.send.songs")
            channel == 0 && pulling -> t("transfer.receive.pulling")
            channel == 0 -> t("transfer.receive.scan_sender")
            receiving -> t("transfer.receive.stop")
            else -> t("transfer.receive.start.action")
        }
    }

    private fun applyModeStyle() {
        modeButtons.forEachIndexed { index, button ->
            button.tag = if (Mode.values()[index] == mode) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL
            ThemeUi.applyButton(button, activity.palette)
        }
    }

    private fun applyChannelStyle() {
        channelButtons.forEachIndexed { index, button ->
            button.tag = if (index == channel) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL
            ThemeUi.applyButton(button, activity.palette)
        }
    }

    private fun scanSender() {
        activity.onTransferAddressScanned = { address ->
            if (isAttachedToWindow) {
                beginPull(address)
            }
        }
        activity.scanTransfer.launch(engine.scanLauncher())
    }

    private fun beginPull(address: String) {
        if (pulling || syncing) return
        val shareUrl = normalizeShareUrl(address)
        if (shareUrl == null) {
            updateStatus(t("transfer.share.invalid"), true)
            return
        }
        pulling = true
        progress = null
        renderBody()
        updatePrimaryButton()
        updateStatus(t("transfer.receive.pulling"))
        engine.receiveFromShare(shareUrl)
    }

    private fun beginSync() {
        if (syncing) return
        val target = selected ?: return updateStatus(t("transfer.sync.need_target"), true)
        if (target.bluetooth) return updateStatus(t("transfer.sync.wifi_only"), true)
        syncing = true
        progress = null
        renderBody()
        updatePrimaryButton()
        updateStatus(t("transfer.sync.running"))
        engine.syncSongs(target.address)
    }

    private fun scanSyncTarget() {
        activity.onTransferAddressScanned = { address ->
            if (isAttachedToWindow && mode == Mode.SYNC) {
                val target = engine.addManualAddress(address)
                if (target == null) updateStatus(t("transfer.manual.invalid"), true) else {
                    selected = target
                    renderBody()
                    updatePrimaryButton()
                    beginSync()
                }
            }
        }
        activity.scanTransfer.launch(engine.scanLauncher())
    }

    private fun addSyncAddressCard() {
        val url = engine.receiveUrl().removeSuffix("/upload") + "/songs"
        body.addView(ThemeUi.card(context, activity.palette) {
            addView(ThemeUi.text(context, t("transfer.sync.address"), 13f, activity.palette, bold = true))
            addView(ThemeUi.text(context, url, 12f, activity.palette, role = ThemeUi.ROLE_ACCENT).apply {
                setTextIsSelectable(true)
            })
            addView(ImageView(context).apply {
                setImageBitmap(engine.qrBitmap(url, ThemeUi.dp(context, 140f)))
                setBackgroundColor(Color.WHITE)
                setPadding(8, 8, 8, 8)
            }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        })
    }

    private fun requestPermissions() {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            permissions += Manifest.permission.BLUETOOTH_CONNECT
            permissions += Manifest.permission.BLUETOOTH_SCAN
            permissions += Manifest.permission.BLUETOOTH_ADVERTISE
        }
        val needed = permissions.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isEmpty()) return
        activity.transferPermissionGranted = false
        activity.onTransferPermissionsGranted = {
            if (mode == Mode.RECEIVE && channel == 1 && receiving) engine.startBluetoothReceiver()
            if (mode == Mode.SEND && channel == 1) {
                loadBluetoothTargets()
                renderBody()
                updatePrimaryButton()
            }
        }
        activity.requestTransferPermissions.launch(permissions.toTypedArray())
    }

    private fun closePage() {
        shutdown()
        onClose?.invoke()
    }

    private fun updateStatus(message: String, error: Boolean = false) {
        if (!isAttachedToWindow) return
        statusView.text = message
        statusView.setTextColor(if (error) activity.palette.accent else activity.palette.sub)
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", bytes / (1L shl 20).toDouble())
        bytes >= 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun formatSpeed(bytesPerSecond: Long): String = formatBytes(bytesPerSecond) + "/s"

    private fun formatDuration(millis: Long): String = when {
        millis >= 60_000 -> String.format(Locale.US, "%dm %ds", millis / 60_000, millis % 60_000 / 1000)
        millis >= 1000 -> String.format(Locale.US, "%.1fs", millis / 1000.0)
        else -> "${millis}ms"
    }

    private fun songLabel(name: String, artist: String, size: Long, chosen: Boolean): String =
        "${if (chosen) "✓ " else ""}$name\n$artist · ${formatBytes(size)}"

    private fun songSortLabel(sort: SongSort): String = t(when (sort) {
        SongSort.TIME -> "transfer.songs.sort.time"
        SongSort.NAME -> "sort.name"
        SongSort.ARTIST -> "sort.artist"
        SongSort.DURATION -> "sort.duration"
        SongSort.SIZE -> "sort.size"
    })

    private fun sortSongs(songs: List<MusicItem>, sort: SongSort, ascending: Boolean): List<MusicItem> {
        val collator = Collator.getInstance(Locale.CHINA)
        val sorted = when (sort) {
            SongSort.TIME -> songs.sortedWith(compareBy({ it.addedAt }, { it.modifiedAt }))
            SongSort.NAME -> songs.sortedWith(compareBy(collator) { it.name })
            SongSort.ARTIST -> songs.sortedWith(compareBy(collator) { "${it.artist} ${it.name}" })
            SongSort.DURATION -> songs.sortedWith(compareBy({ it.duration }, { it.name.lowercase(Locale.ROOT) }))
            SongSort.SIZE -> songs.sortedWith(compareBy({ it.size }, { it.name.lowercase(Locale.ROOT) }))
        }
        return if (ascending) sorted else sorted.reversed()
    }

    private fun isLocalAudio(uri: String): Boolean {
        val scheme = runCatching { Uri.parse(uri).scheme }.getOrNull()
        return scheme == "content" || scheme == "file" || (scheme == null && uri.startsWith("/"))
    }

    private fun targetAddress(target: TransferTarget): String {
        if (target.bluetooth) return target.address
        val uri = runCatching { Uri.parse(target.address) }.getOrNull() ?: return target.address
        val host = uri.host ?: return target.address
        return if (uri.port > 0) "$host:${uri.port}" else host
    }
}
