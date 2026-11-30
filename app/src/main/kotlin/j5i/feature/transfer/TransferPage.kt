package j5i.spatial8d.feature.transfer

import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import j5i.spatial8d.MainActivity
import j5i.spatial8d.ui.AppLanguage
import j5i.spatial8d.ui.ThemeUi

internal class TransferPage(private val activity: MainActivity) : LinearLayout(activity) {
    private val tabs = mutableListOf<Button>()
    private lateinit var statusView: TextView
    private lateinit var body: LinearLayout
    private var channel = 0
    private var selectedDevice: String? = null
    private var qrConfirmed = false

    init {
        orientation = VERTICAL
        setBackgroundColor(activity.palette.background)
        setPadding(
            ThemeUi.space(context, ThemeUi.PAGE_INSET),
            ThemeUi.space(context, 8f),
            ThemeUi.space(context, ThemeUi.PAGE_INSET),
            ThemeUi.space(context, 10f)
        )

        addView(
            ThemeUi.text(
                context,
                AppLanguage.text(context, "settings.transfer.demo"),
                ThemeUi.TEXT_TITLE,
                activity.palette,
                bold = true
            )
        )

        val tabRow = ThemeUi.row(context)
        listOf(
            "transfer.channel.wifi",
            "transfer.bluetooth",
            "transfer.qr_code"
        ).forEachIndexed { index, key ->
            val tab = ThemeUi.button(
                context,
                activity.palette,
                AppLanguage.text(context, key),
                ThemeUi.ROLE_CONTROL,
                48f
            ).apply {
                setOnClickListener { selectChannel(index) }
            }
            tabs.add(tab)
            tabRow.addView(
                tab,
                LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (index > 0) leftMargin = ThemeUi.dp(context, 6f)
                }
            )
        }
        addView(
            tabRow,
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = ThemeUi.dp(context, 8f)
            }
        )

        statusView = ThemeUi.text(context, "", 11f, activity.palette, role = ThemeUi.ROLE_SUB).apply {
            gravity = Gravity.TOP
            minHeight = ThemeUi.dp(context, 32f)
            setPadding(0, ThemeUi.dp(context, 6f), 0, ThemeUi.dp(context, 2f))
        }
        addView(statusView)

        body = LinearLayout(context).apply { orientation = VERTICAL }
        addView(
            ScrollView(context).apply {
                isFillViewport = true
                addView(body, ViewGroup.LayoutParams(-1, -2))
            },
            LinearLayout.LayoutParams(-1, 0, 1f)
        )

        addView(ThemeUi.row(context, Gravity.CENTER).apply {
            addView(ThemeUi.button(context, activity.palette, AppLanguage.text(context, "transfer.send"),
                ThemeUi.ROLE_ACCENT_FILL, 48f).apply { setOnClickListener { confirm("send") } },
                LinearLayout.LayoutParams(0, -2, 1f))
            addView(ThemeUi.button(context, activity.palette, AppLanguage.text(context, "transfer.receive.confirm"),
                ThemeUi.ROLE_CONTROL, 48f).apply { setOnClickListener { confirm("receive") } },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ThemeUi.dp(context, 8f) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 6f) })
        addView(ThemeUi.button(context, activity.palette, AppLanguage.text(context, "cancel"),
            ThemeUi.ROLE_SURFACE_ALT, 48f).apply { setOnClickListener { reset() } },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = ThemeUi.dp(context, 6f) })

        selectChannel(0)
    }

    private fun selectChannel(index: Int) {
        channel = index
        selectedDevice = null
        qrConfirmed = false
        tabs.forEachIndexed { current, tab ->
            tab.text = AppLanguage.text(
                context,
                when (current) {
                    0 -> "transfer.channel.wifi"
                    1 -> "transfer.bluetooth"
                    else -> "transfer.qr_code"
                }
            )
            tab.tag = if (current == channel) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL
            ThemeUi.applyButton(tab, activity.palette)
        }
        renderBody()
        updateStatus(
            when (channel) {
                0 -> AppLanguage.text(context, "transfer.status.wifi")
                1 -> AppLanguage.text(context, "transfer.status.bluetooth")
                else -> AppLanguage.text(context, "transfer.status.qr")
            }
        )
    }

    private fun renderBody() {
        body.removeAllViews()
        body.addView(
            ThemeUi.text(context, AppLanguage.text(context, "settings.transfer.hint"), 12f,
                activity.palette, role = ThemeUi.ROLE_SUB).apply {
                setPadding(0, ThemeUi.dp(context, 8f), 0, ThemeUi.dp(context, 8f))
            }
        )
        if (channel == 2) renderQr() else renderDevices()
    }

    private fun renderDevices() {
        body.addView(
            ThemeUi.card(context, activity.palette) {
                addView(
                    ThemeUi.text(
                        context,
                        AppLanguage.text(context, "transfer.devices.title"),
                        13f,
                        activity.palette,
                        bold = true
                    )
                )
                addView(
                    ThemeUi.text(
                        context,
                        AppLanguage.text(context, "transfer.devices.hint"),
                        11f,
                        activity.palette,
                        role = ThemeUi.ROLE_SUB
                    ).apply { setPadding(0, ThemeUi.dp(context, 3f), 0, 0) }
                )

                listOf(
                    AppLanguage.text(context, "transfer.device.demo1"),
                    AppLanguage.text(context, "transfer.device.demo2")
                ).forEach { name ->
                    val selected = name == selectedDevice
                    val label = if (selected) {
                        AppLanguage.text(context, "transfer.device.selected").format(name)
                    } else {
                        AppLanguage.text(context, "transfer.device.unselected").format(name)
                    }
                    addView(
                        ThemeUi.button(
                            context,
                            activity.palette,
                            label,
                            if (selected) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL,
                            48f
                        ).apply {
                            setOnClickListener {
                                selectedDevice = name
                                renderBody()
                                updateStatus(
                                    AppLanguage.text(context, "transfer.status.selected").format(name)
                                )
                            }
                        },
                        LinearLayout.LayoutParams(-1, -2).apply {
                            topMargin = ThemeUi.dp(context, 8f)
                        }
                    )
                }
            }
        )
        addPermissionCard()
    }

    private fun renderQr() {
        body.addView(
            ThemeUi.card(context, activity.palette) {
                addView(
                    ThemeUi.text(
                        context,
                        AppLanguage.text(context, "transfer.qr.title"),
                        13f,
                        activity.palette,
                        bold = true
                    )
                )
                addView(
                    ThemeUi.text(
                        context,
                        AppLanguage.text(context, "transfer.qr.body"),
                        11f,
                        activity.palette,
                        role = ThemeUi.ROLE_SUB
                    ).apply {
                        gravity = Gravity.TOP
                        setPadding(0, ThemeUi.dp(context, 4f), 0, 0)
                    }
                )
                val statusLabel = if (qrConfirmed) {
                    AppLanguage.text(context, "transfer.qr.scanned")
                } else {
                    AppLanguage.text(context, "transfer.qr.unscanned")
                }
                addView(
                    ThemeUi.text(context, statusLabel, 11f, activity.palette, role = ThemeUi.ROLE_ACCENT).apply {
                        setPadding(0, ThemeUi.dp(context, 8f), 0, 0)
                    }
                )
                addView(
                    ThemeUi.button(
                        context,
                        activity.palette,
                        AppLanguage.text(
                            context,
                            if (qrConfirmed) "transfer.qr.undo_simulate" else "transfer.qr.simulate"
                        ),
                        if (qrConfirmed) ThemeUi.ROLE_ACCENT_FILL else ThemeUi.ROLE_CONTROL,
                        48f
                    ).apply {
                        setOnClickListener {
                            qrConfirmed = !qrConfirmed
                            renderBody()
                            updateStatus(
                                if (qrConfirmed) {
                                    AppLanguage.text(context, "transfer.status.qr_scanned")
                                } else {
                                    AppLanguage.text(context, "transfer.status.qr_unscanned")
                                }
                            )
                        }
                    },
                    LinearLayout.LayoutParams(-1, -2).apply {
                        topMargin = ThemeUi.dp(context, 8f)
                    }
                )
            }
        )
        addPermissionCard()
    }

    private fun addPermissionCard() {
        val hint = when (channel) {
            0 -> AppLanguage.text(context, "transfer.permission.wifi")
            1 -> AppLanguage.text(context, "transfer.permission.bluetooth")
            else -> AppLanguage.text(context, "transfer.permission.qr")
        }
        body.addView(
            ThemeUi.card(context, activity.palette) {
                addView(
                    ThemeUi.text(
                        context,
                        AppLanguage.text(context, "info.privacy"),
                        12f,
                        activity.palette,
                        bold = true,
                        role = ThemeUi.ROLE_ACCENT
                    )
                )
                addView(
                    ThemeUi.text(context, hint, 11f, activity.palette, role = ThemeUi.ROLE_SUB).apply {
                        gravity = Gravity.TOP
                        setPadding(0, ThemeUi.dp(context, 4f), 0, 0)
                    }
                )
            }
        )
    }

    private fun confirm(action: String) {
        if (channel == 2) {
            updateStatus(
                if (qrConfirmed) {
                    AppLanguage.text(context, "transfer.validation.qr_ok")
                } else {
                    AppLanguage.text(context, "transfer.validation.qr_missing")
                },
                error = !qrConfirmed
            )
            return
        }

        val device = selectedDevice
        if (device == null) {
            updateStatus(
                AppLanguage.text(context, "transfer.validation.no_device"),
                error = true
            )
            return
        }

        val actionLabel = if (action == "send") {
            AppLanguage.text(context, "transfer.action.send")
        } else {
            AppLanguage.text(context, "transfer.action.receive")
        }
        updateStatus(
            AppLanguage.text(context, "transfer.validation.device").format(actionLabel, device)
        )
    }

    private fun reset() {
        selectedDevice = null
        qrConfirmed = false
        renderBody()
        updateStatus(
            AppLanguage.text(context, "transfer.status.cancelled")
        )
    }

    private fun updateStatus(message: String, error: Boolean = false) {
        statusView.text = message
        statusView.tag = if (error) ThemeUi.ROLE_ACCENT else ThemeUi.ROLE_SUB
        statusView.setTextColor(if (error) activity.palette.accent else activity.palette.sub)
    }
}
