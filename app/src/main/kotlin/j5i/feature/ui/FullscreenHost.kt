package j5i.spatial8d.feature.ui

import android.view.View
import android.view.ViewGroup
import j5i.spatial8d.MainActivity

internal data class FullscreenMount(
    val view: View,
    val container: ViewGroup,
    val index: Int,
    val params: ViewGroup.LayoutParams?
)

private val fullscreenMounts = mutableMapOf<View, FullscreenMount>()

internal fun FullscreenMount.restore() {
    (view.parent as? ViewGroup)?.removeView(view)
    container.addView(view, index.coerceAtMost(container.childCount), params ?: view.layoutParams)
}

internal fun MainActivity.rememberFullscreenHost(view: View, container: ViewGroup) {
    fullscreenMounts[view] = FullscreenMount(
        view, container, container.indexOfChild(view).coerceAtLeast(0), view.layoutParams
    )
}

internal fun MainActivity.rememberCurrentFullscreenHost(view: View) {
    val container = view.parent as? ViewGroup ?: return
    fullscreenMounts[view] = FullscreenMount(
        view, container, container.indexOfChild(view).coerceAtLeast(0), view.layoutParams
    )
}

internal fun MainActivity.restoreFullscreenHost(view: View) {
    fullscreenMounts.remove(view)?.restore()
}

internal fun MainActivity.setPageSwipeEnabled(enabled: Boolean) {
    appPages?.setSwipeEnabled(enabled)
}

internal fun MainActivity.isPlayerPageVisible(): Boolean = playerPage?.root?.visibility == android.view.View.VISIBLE
