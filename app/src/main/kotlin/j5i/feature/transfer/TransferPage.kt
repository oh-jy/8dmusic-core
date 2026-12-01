package j5i.spatial8d.feature.transfer

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import j5i.spatial8d.MainActivity
import j5i.spatial8d.ui.AppLanguage
import j5i.spatial8d.ui.ThemeUi
import kotlin.concurrent.thread

internal class TransferPage(private val activity: MainActivity) : LinearLayout(activity) {
    private val tabs = mutableListOf<Button>()
    private lateinit var statusView: TextView
    private lateinit var body: LinearLayout
    private val engine = TransferEngine(activity)
    private var channel = 0
    private var targets = emptyList<TransferTarget>()
    private var selected: TransferTarget? = null
    private var showingQr = false

    init {
        orientation = VERTICAL
        ThemeUi.applyBackground(this, activity.palette)
        setPadding(
            ThemeUi.space(context, ThemeUi.PAGE_INSET),
            ThemeUi.space(context, 8f),
            ThemeUi.space(context, ThemeUi.PAGE_INSET),
            ThemeUi.space(context, 10f)
        )
        addView(ThemeUi.text(context, t("settings.transfer"), ThemeUi.TEXT_TITLE, activity.palette, bold = true))
        val tabRow = ThemeUi.row(context)
        listOf("transfer.channel.wifi", "transfer.bluetooth", "transfer.qr_code").forEachIndexed { index, key ->
            val tab = ThemeUi.button(context, activity.palette, t(key), ThemeUi.ROLE_CONTROL, 48f).apply {
                setOnClickListener { selectChannel(index) }
            }
            tabs.add(tab)
            tabRow.addView(tab, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (index > 0) leftMargin = ThemeUi.dp(context, 6f)
            })
        }
        addView(tabRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 8f) })
        statusView = ThemeUi.text(context, "", 11f, activity.palette, role = ThemeUi.ROLE_SUB).apply {
            gravity = Gravity.TOP
            minHeight = ThemeUi.dp(context, 32f)
            setPadding(0, ThemeUi.dp(context, 6f), 0, ThemeUi.dp(context, 2f))
        }
        addView(statusView)
        body = LinearLayout(context).apply { orientation = VERTICAL }
        addView(ScrollView(context).apply {
            isFillViewport = true
            addView(body, ViewGroup.LayoutParams(-1, -2))
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(ThemeUi.row(context, Gravity.CENTER).apply {
            addView(ThemeUi.button(context, activity.palette, t("transfer.send"), ThemeUi.ROLE_ACCENT_FILL, 48f).apply {
                setOnClickListener { send() }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ThemeUi.button(context, activity.palette, t("transfer.receive.confirm"), ThemeUi.ROLE_CONTROL, 48f).apply {
                setOnClickListener { receive() }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ThemeUi.dp(context, 8f) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 6f) })
        addView(ThemeUi.button(context, activity.palette, t("cancel"), ThemeUi.ROLE_SURFACE_ALT, 48f).apply {
            setOnClickListener { reset() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 6f) })
        engine.onStatus = ::updateStatus
        engine.onDiscovered = { found ->
            targets = (targets + found).distinctBy { it.address }
            selected = targets.firstOrNull()
            renderBody()
        }
        val pending = activity.pendingTransferAddress.trim()
        if (pending.isNotBlank()) {
            activity.pendingTransferAddress = ""
            engine.addManualAddress(pending)
        }
        selectChannel(0)
    }

    private fun t(key: String) = AppLanguage.text(context, key)

    private fun selectChannel(index: Int) {
        channel = index
        targets = if (index == 0 && selected?.address?.startsWith("http") == true) listOf(selected!!) else emptyList()
        showingQr = false
        tabs.forEachIndexed { current, tab ->
            tab.text = t(listOf("transfer.channel.wifi", "transfer.bluetooth", "transfer.qr_code")[current])
            tab.tag = if (current == channel) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL
            ThemeUi.applyButton(tab, activity.palette)
        }
        renderBody()
        updateStatus(t(when (channel) {
            0 -> "transfer.status.wifi"
            1 -> "transfer.status.bluetooth"
            else -> "transfer.status.qr"
        }))
    }

    private fun renderBody() {
        body.removeAllViews()
        body.addView(ThemeUi.text(context, t("settings.transfer.hint"), 12f, activity.palette,
            role = ThemeUi.ROLE_SUB).apply {
            setPadding(0, ThemeUi.dp(context, 8f), 0, ThemeUi.dp(context, 8f))
        })
        when (channel) {
            0 -> renderWifi()
            1 -> renderBluetooth()
            else -> renderQr()
        }
        addPermissionCard()
    }

    private fun renderWifi() {
        renderDevices()
        body.addView(ThemeUi.button(context, activity.palette, t("transfer.start.discovery"),
            ThemeUi.ROLE_CONTROL, 44f).apply {
            setOnClickListener { engine.discoverWifi() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 8f) })
        body.addView(ThemeUi.text(context, "${t("transfer.address")}: ${engine.receiveUrl()}", 11f,
            activity.palette, role = ThemeUi.ROLE_ACCENT).apply {
            setTextIsSelectable(true)
            setPadding(0, ThemeUi.dp(context, 6f), 0, 0)
        })
    }

    private fun renderBluetooth() {
        renderDevices()
        body.addView(ThemeUi.button(context, activity.palette, t("transfer.start.bluetooth"),
            ThemeUi.ROLE_CONTROL, 44f).apply {
            setOnClickListener {
                if (!engine.hasBluetoothPermission()) {
                    requestPermissions()
                    return@setOnClickListener
                }
                targets = engine.bluetoothDevices()
                selected = targets.firstOrNull()
                updateStatus(if (targets.isEmpty()) t("transfer.devices.empty") else t("transfer.status.selected").format(selected?.name.orEmpty()))
                renderBody()
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 8f) })
    }

    private fun renderDevices() {
        body.addView(ThemeUi.card(context, activity.palette) {
            addView(ThemeUi.text(context, t("transfer.devices.title"), 13f, activity.palette, bold = true))
            addView(ThemeUi.text(context, t("transfer.devices.hint"), 11f, activity.palette,
                role = ThemeUi.ROLE_SUB).apply { setPadding(0, ThemeUi.dp(context, 3f), 0, 0) })
            if (targets.isEmpty()) {
                addView(ThemeUi.text(context, t("transfer.devices.empty"), 12f, activity.palette,
                    role = ThemeUi.ROLE_SUB).apply { setPadding(0, ThemeUi.dp(context, 10f), 0, 0) })
            }
            targets.forEach { target ->
                val isSelected = selected?.address == target.address
                addView(ThemeUi.button(context, activity.palette,
                    t(if (isSelected) "transfer.device.selected" else "transfer.device.unselected").format(target.name),
                    if (isSelected) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL, 44f).apply {
                    setOnClickListener {
                        selected = target
                        updateStatus(t("transfer.status.selected").format(target.name))
                        renderBody()
                    }
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 6f) })
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 8f) })
    }

    private fun renderQr() {
        body.addView(ThemeUi.card(context, activity.palette) {
            addView(ThemeUi.text(context, t("transfer.qr.title"), 13f, activity.palette, bold = true))
            addView(ThemeUi.text(context, t("transfer.qr.body"), 11f, activity.palette,
                role = ThemeUi.ROLE_SUB).apply { setPadding(0, ThemeUi.dp(context, 4f), 0, 0) })
            addView(ThemeUi.text(context,
                t(if (selected?.address?.startsWith("http") == true) "transfer.qr.scanned" else "transfer.qr.unscanned"),
                11f, activity.palette, role = ThemeUi.ROLE_ACCENT).apply { setPadding(0, ThemeUi.dp(context, 8f), 0, 0) })
            if (showingQr) {
                addView(ImageView(context).apply {
                    setImageBitmap(engine.qrBitmap(engine.receiveUrl(), ThemeUi.dp(context, 180f).coerceAtLeast(1)))
                    adjustViewBounds = true
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setBackgroundColor(Color.WHITE)
                    setPadding(ThemeUi.dp(context, 8f), ThemeUi.dp(context, 8f), ThemeUi.dp(context, 8f), ThemeUi.dp(context, 8f))
                }, LinearLayout.LayoutParams(-2, -2).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = ThemeUi.dp(context, 10f)
                })
            }
            addView(ThemeUi.button(context, activity.palette,
                t(if (showingQr) "transfer.qr.scan" else "transfer.qr.show"),
                ThemeUi.ROLE_CONTROL, 44f).apply {
                setOnClickListener {
                    if (showingQr) activity.scanTransfer.launch(engine.scanLauncher()) else showingQr = true
                    renderBody()
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 8f) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 8f) })
    }

    private fun addPermissionCard() {
        val hint = t(when (channel) {
            0 -> "transfer.permission.wifi"
            1 -> "transfer.permission.bluetooth"
            else -> "transfer.permission.qr"
        })
        body.addView(ThemeUi.card(context, activity.palette) {
            addView(ThemeUi.text(context, t("info.privacy"), 12f, activity.palette, bold = true,
                role = ThemeUi.ROLE_ACCENT))
            addView(ThemeUi.text(context, hint, 11f, activity.palette, role = ThemeUi.ROLE_SUB).apply {
                gravity = Gravity.TOP
                setPadding(0, ThemeUi.dp(context, 4f), 0, 0)
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 8f) })
    }

    private fun send() {
        val target = selected ?: return updateStatus(t("transfer.validation.no_device"), true)
        if (channel == 0 && !target.address.startsWith("http") && !isIpAddress(target.address)) {
            return updateStatus(t("transfer.validation.qr_missing"), true)
        }
        activity.openTransferFiles.launch(arrayOf("*/*"))
        post {
            val uris = activity.pendingTransferUris
            activity.pendingTransferUris = emptyList()
            if (uris.isEmpty()) return@post updateStatus(t("transfer.no_files"), true)
            updateStatus(t("transfer.sending").format(uris.size))
            thread(name = "8d-transfer-send") {
                val result = runCatching {
                    if (target.bluetooth) engine.sendBluetooth(target, uris) else engine.sendHttp(target, uris)
                }
                post {
                    result.onSuccess { updateStatus(t("transfer.sent").format(uris.size)) }
                        .onFailure { updateStatus(t("transfer.error").format(it.message.orEmpty()), true) }
                }
            }
        }
    }

    private fun receive() {
        engine.startReceiver()
        if (channel == 1) {
            if (!engine.hasBluetoothPermission()) requestPermissions()
            else engine.startBluetoothReceiver()
        }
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
        activity.requestTransferPermissions.launch(permissions.toTypedArray())
    }

    private fun reset() {
        engine.stopReceiver()
        selected = null
        targets = emptyList()
        showingQr = false
        activity.pendingTransferAddress = ""
        renderBody()
        updateStatus(t("transfer.status.cancelled"))
    }

    private fun updateStatus(message: String, error: Boolean = false) {
        statusView.text = message
        statusView.setTextColor(if (error) activity.palette.accent else activity.palette.sub)
    }

    private fun isIpAddress(value: String) = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(value)
}
