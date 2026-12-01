package j5i.spatial8d.feature.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import j5i.spatial8d.ui.ThemeUi

internal enum class AppPage(val label: String) {
    HOME("首页"),
    FM("FM"),
    ONLINE("在线音频"),
    VIDEO("在线视频")
}

internal class AppPageHost(context: Context) : FrameLayout(context) {
    internal var currentPage = AppPage.HOME
    internal var pageChangeListener: ((AppPage) -> Unit)? = null

    private val pageCount = AppPage.entries.size
    private val startPosition = Int.MAX_VALUE / 2 / pageCount * pageCount
    private val pageViews = mutableMapOf<AppPage, View>()
    private val pager = ViewPager2(context)
    private val pagerAdapter = object : RecyclerView.Adapter<PageHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder =
            PageHolder(FrameLayout(parent.context).apply {
                layoutParams = FrameLayout.LayoutParams(-1, -1)
            })

        override fun onBindViewHolder(holder: PageHolder, position: Int) {
            val page = pageAt(position)
            val view = pageViews[page] ?: return
            val container = holder.itemView as ViewGroup
            container.removeAllViews()
            (view.parent as? ViewGroup)?.removeView(view)
            container.addView(view, FrameLayout.LayoutParams(-1, -1))
        }

        override fun getItemCount(): Int = Int.MAX_VALUE
    }

    init {
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        pager.adapter = pagerAdapter
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                currentPage = pageAt(position)
                pageChangeListener?.invoke(currentPage)
            }
        })
        pager.setCurrentItem(startPosition, false)
        addView(pager, FrameLayout.LayoutParams(-1, -1))
    }

    fun register(page: AppPage, view: View) {
        if (page != AppPage.HOME) {
            view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            view.setPadding(ThemeUi.dp(context, 10f), ThemeUi.dp(context, 6f), ThemeUi.dp(context, 10f), 0)
        }
        pageViews[page] = view
        pagerAdapter.notifyDataSetChanged()
    }

    fun view(page: AppPage): View? = pageViews[page]

    fun switchTo(page: AppPage, animate: Boolean = true) {
        if (page == currentPage) return
        currentPage = page
        val currentIndex = pageAt(pager.currentItem).ordinal
        var offset = (page.ordinal - currentIndex + pageCount) % pageCount
        if (offset > pageCount / 2) offset -= pageCount
        pager.setCurrentItem(pager.currentItem + offset, animate)
        pageChangeListener?.invoke(page)
    }

    fun setSwipeEnabled(enabled: Boolean) {
        pager.isUserInputEnabled = enabled
    }

    private fun pageAt(position: Int): AppPage =
        AppPage.entries[((position % pageCount) + pageCount) % pageCount]

    internal class PageHolder(view: View) : RecyclerView.ViewHolder(view)
}
