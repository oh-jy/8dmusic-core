package j5i.spatial8d.ui

import android.content.Context
import android.content.res.Configuration

data class UiMetrics(val fontPercent: Int = 100, val spacingPercent: Int = 100) {
    val fontScale: Float get() = fontPercent.coerceIn(85, 130) / 100f
    val spacingScale: Float get() = spacingPercent.coerceIn(80, 130) / 100f

    fun normalized() = UiMetrics(fontPercent.coerceIn(85, 130), spacingPercent.coerceIn(80, 130))

    fun save(context: Context) {
        val value = normalized()
        context.getSharedPreferences("spatial8d", Context.MODE_PRIVATE).edit()
            .putInt("uiFontPercent", value.fontPercent)
            .putInt("uiSpacingPercent", value.spacingPercent)
            .apply()
    }

    companion object {
        fun load(context: Context): UiMetrics {
            val preferences = context.getSharedPreferences("spatial8d", Context.MODE_PRIVATE)
            return UiMetrics(preferences.getInt("uiFontPercent", 100),
                preferences.getInt("uiSpacingPercent", 100)).normalized()
        }

        fun wrap(context: Context): Context = context.createConfigurationContext(
            Configuration(context.resources.configuration).apply {
                fontScale *= load(context).fontScale
            }
        )
    }
}
