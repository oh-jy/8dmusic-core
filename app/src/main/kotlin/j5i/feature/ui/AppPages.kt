package j5i.spatial8d.feature.ui

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import j5i.spatial8d.ui.ThemeUi
import kotlin.math.abs

internal enum class AppPage(val label: String) {
    HOME("首页"),
    FM("FM"),
    ONLINE("在线音频"),
    VIDEO("在线视频")
}

internal class AppPageHost(context: Context) : FrameLayout(context) {
    companion object {
        private const val ENABLED_PAGES_KEY = "enabledAppPages"
        private val DEFAULT_ENABLED_PAGES = setOf(AppPage.HOME)

        fun encodeEnabledPages(pages: Set<AppPage>): String =
            AppPage.entries.filter { it in pages }.joinToString(",") { it.name }

        fun decodeEnabledPages(raw: String?): Set<AppPage> = when (raw) {
            null -> DEFAULT_ENABLED_PAGES
            "" -> emptySet()
            else -> raw.split(',').mapNotNull { name -> AppPage.entries.firstOrNull { it.name == name } }.toSet()
        }

        fun carouselPages(enabledPages: Set<AppPage>): List<AppPage> =
            AppPage.entries.filter { it in enabledPages }

        fun nextIndex(currentIndex: Int, delta: Int, pageCount: Int): Int =
            if (pageCount <= 1) 0 else ((currentIndex + delta) % pageCount + pageCount) % pageCount
    }

    internal var currentPage = AppPage.HOME
    internal var pageChangeListener: ((AppPage) -> Unit)? = null

    private val pageViews = mutableMapOf<AppPage, View>()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val overlay = FrameLayout(context).apply {
        visibility = View.GONE
        isClickable = true
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
    }
    private val pageHost = object : FrameLayout(context) {
        private var downX = 0f
        private var downY = 0f
        private var intercepted = false

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    intercepted = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (canSwipe() && !intercepted && abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                        intercepted = true
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    intercepted = false
                }
            }
            return super.onInterceptTouchEvent(event)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!canSwipe()) return super.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - downX
                    if (abs(dx) > touchSlop) step(if (dx > 0) -1 else 1)
                    intercepted = false
                    return true
                }
                MotionEvent.ACTION_CANCEL -> intercepted = false
            }
            return super.onTouchEvent(event)
        }
    }
    private val preferences = context.getSharedPreferences("spatial8d", Context.MODE_PRIVATE)
    private var swipeEnabled = true
    private var enabledPages = decodeEnabledPages(preferences.getString(ENABLED_PAGES_KEY, null)) + AppPage.HOME
    private var visiblePages = carouselPages(enabledPages)
    private var currentIndex = visiblePages.indexOf(AppPage.HOME).coerceAtLeast(0)
    private var lastEnabledPage = AppPage.HOME
    private var overlayPage: AppPage? = null

    init {
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        addView(pageHost, FrameLayout.LayoutParams(-1, -1))
        addView(overlay, FrameLayout.LayoutParams(-1, -1))
        syncSwipeEnabled()
    }

    fun enabledPages(): Set<AppPage> = enabledPages

    fun setEnabledPages(pages: Set<AppPage>) {
        enabledPages = pages + AppPage.HOME
        preferences.edit().putString(ENABLED_PAGES_KEY, encodeEnabledPages(enabledPages)).apply()
        visiblePages = carouselPages(enabledPages)
        if (lastEnabledPage !in visiblePages) lastEnabledPage = AppPage.HOME
        hideOverlay()
        currentPage = lastEnabledPage
        currentIndex = visiblePages.indexOf(currentPage).coerceAtLeast(0)
        showPage(currentIndex)
        syncSwipeEnabled()
    }

    fun register(page: AppPage, view: View) {
        if (page != AppPage.HOME) {
            view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            view.setPadding(ThemeUi.dp(context, 10f), ThemeUi.dp(context, 6f), ThemeUi.dp(context, 10f), 0)
        }
        pageViews[page] = view
        if (page == currentPage && pageHost.childCount == 0) showPage(currentIndex)
    }

    fun view(page: AppPage): View? = pageViews[page]

    fun switchTo(page: AppPage, animate: Boolean = true) {
        if (page !in enabledPages) {
            showOverlay(page)
            currentPage = page
            pageChangeListener?.invoke(page)
            return
        }
        hideOverlay()
        val index = visiblePages.indexOf(page).coerceAtLeast(0)
        lastEnabledPage = page
        showPage(index)
    }

    fun setSwipeEnabled(enabled: Boolean) {
        if (swipeEnabled == enabled) return
        swipeEnabled = enabled
        syncSwipeEnabled()
    }

    private fun canSwipe(): Boolean =
        swipeEnabled && overlayPage == null && visiblePages.size > 1

    private fun step(delta: Int) {
        if (!canSwipe()) return
        showPage(nextIndex(currentIndex, delta, visiblePages.size))
    }

    private fun showPage(index: Int) {
        val page = visiblePages.getOrNull(index) ?: return
        val view = pageViews[page] ?: return
        currentIndex = index
        currentPage = page
        if (pageHost.childCount == 1 && pageHost.getChildAt(0) === view) {
            pageChangeListener?.invoke(page)
            return
        }
        (view.parent as? ViewGroup)?.removeView(view)
        pageHost.removeAllViews()
        pageHost.addView(view, FrameLayout.LayoutParams(-1, -1))
        pageChangeListener?.invoke(page)
    }

    private fun syncSwipeEnabled() {
        pageHost.isClickable = canSwipe()
    }

    private fun showOverlay(page: AppPage) {
        val view = pageViews[page] ?: return
        overlayPage?.let { previous ->
            pageViews[previous]?.let { previousView ->
                (previousView.parent as? ViewGroup)?.removeView(previousView)
            }
        }
        (view.parent as? ViewGroup)?.removeView(view)
        overlay.removeAllViews()
        overlay.addView(view, FrameLayout.LayoutParams(-1, -1))
        overlay.visibility = View.VISIBLE
        overlayPage = page
        syncSwipeEnabled()
    }

    private fun hideOverlay() {
        val page = overlayPage ?: return
        pageViews[page]?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
        }
        overlay.removeAllViews()
        overlay.visibility = View.GONE
        overlayPage = null
        syncSwipeEnabled()
    }
}
