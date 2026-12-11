package j5i.spatial8d.feature.ui

import android.os.SystemClock
import android.widget.SeekBar
import j5i.spatial8d.MainActivity

internal fun MainActivity.bindPlaybackSeek(bar: SeekBar, preview: (Double) -> Unit) {
    bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        private fun target() = (service?.playbackDuration ?: 0.0) * bar.progress / bar.max

        private fun commit() {
            if (isLive || SystemClock.elapsedRealtime() < seekGuardUntil) return
            service?.seekPlayback(target())
        }

        override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
            if (!fromUser || isLive) return
            preview(target())
            if (!seeking) commit()
        }

        override fun onStartTrackingTouch(seekBar: SeekBar) { seeking = true }

        override fun onStopTrackingTouch(seekBar: SeekBar) {
            commit()
            seeking = false
            refreshPlayback()
        }
    })
}
