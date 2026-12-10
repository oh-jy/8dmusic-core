package j5i.spatial8d.ui

import android.graphics.drawable.Animatable
import android.widget.ImageButton
import j5i.spatial8d.R

internal fun ImageButton.updatePlaybackIcon(loading: Boolean, wasLoading: Boolean, playing: Boolean) {
    if (loading != wasLoading || !loading) {
        (drawable as? Animatable)?.stop()
        setImageResource(if (loading) R.drawable.ic_loading else if (playing) R.drawable.ic_pause else R.drawable.ic_play)
    }
    if (loading) (drawable as? Animatable)?.let { if (!it.isRunning) it.start() }
    contentDescription = AppLanguage.text(context, if (loading) "status.preparing" else if (playing) "pause" else "play")
    isEnabled = !loading
}
