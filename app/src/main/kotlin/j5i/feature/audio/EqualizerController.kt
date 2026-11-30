package j5i.spatial8d.feature.audio

import android.content.Context
import j5i.spatial8d.audio.SpatialPlayer
import j5i.spatial8d.audio.RadioPlayer
import j5i.spatial8d.ui.AppLanguage

internal data class EqualizerPreset(val key: String, val gains: List<Short>) {
    fun label(context: Context): String = AppLanguage.text(context, key)
}

internal object EqualizerPresets {
    val bandLabels = listOf("60", "230", "910", "3.6K", "14K")
    val bandCount get() = bandLabels.size
    val all = listOf(
        EqualizerPreset("original", listOf(0, 0, 0, 0, 0)),
        EqualizerPreset("equalizer.preset.pop", listOf(2, 4, 1, -1, 2)),
        EqualizerPreset("equalizer.preset.rock", listOf(6, 3, -1, 3, 5)),
        EqualizerPreset("equalizer.preset.jazz", listOf(3, 1, 2, 3, 2)),
        EqualizerPreset("equalizer.preset.classical", listOf(4, 2, 0, 3, 4)),
        EqualizerPreset("equalizer.preset.electronic", listOf(5, 3, 0, 4, 6)),
        EqualizerPreset("equalizer.preset.vocal", listOf(-1, 2, 6, 3, -1)),
        EqualizerPreset("equalizer.preset.bass_boost", listOf(8, 5, 0, -1, -2)),
        EqualizerPreset("equalizer.preset.treble_clarity", listOf(-2, -1, 0, 5, 8)),
        EqualizerPreset("equalizer.preset.night", listOf(3, 1, 0, 1, 3))
    )
}

internal class EqualizerController(private val context: Context) {
    private val preferences = context.getSharedPreferences("equalizer", Context.MODE_PRIVATE)
    private var target: SpatialPlayer? = null
    private var radio: RadioPlayer? = null
    private var currentPreset = preferences.getInt("preset", 0)
    private val customGains = MutableList(EqualizerPresets.bandCount) { index ->
        preferences.getInt("band_$index", 0).toShort()
    }

    val presetIndex: Int get() = currentPreset
    val presetName: String get() = if (currentPreset < 0) AppLanguage.text(context, "equalizer.custom")
        else EqualizerPresets.all.getOrNull(currentPreset)?.label(context).orEmpty()
    val custom: Boolean get() = currentPreset < 0
    fun isPresetSelected(index: Int): Boolean = currentPreset == index
    fun gains(): List<Short> = customGains.toList()

    fun release() {
        target = null
        radio = null
    }

    fun apply(index: Int) {
        currentPreset = index.coerceIn(0, EqualizerPresets.all.lastIndex)
        val preset = EqualizerPresets.all[currentPreset]
        preset.gains.forEachIndexed { band, gain ->
            if (band < customGains.size) customGains[band] = gain
        }
        save()
        applyGains()
    }

    fun setBandGain(index: Int, gain: Int) {
        if (index !in customGains.indices) return
        customGains[index] = gain.coerceIn(-12, 12).toShort()
        currentPreset = -1
        save()
        applyGains()
    }

    fun reset() {
        customGains.fill(0)
        currentPreset = 0
        save()
        applyGains()
    }

    private fun save() {
        preferences.edit().apply {
            putInt("preset", currentPreset)
            customGains.forEachIndexed { index, gain -> putInt("band_$index", gain.toInt()) }
        }.apply()
    }

    private fun applyGains() {
        val gains = IntArray(customGains.size) { customGains[it].toInt() }
        target?.setEqualizerGains(gains)
        radio?.setEqualizerGains(gains)
    }

    fun sync(player: SpatialPlayer?, radioPlayer: RadioPlayer?) {
        if (target === player && radio === radioPlayer) return
        target = player
        radio = radioPlayer
        applyGains()
    }
}
