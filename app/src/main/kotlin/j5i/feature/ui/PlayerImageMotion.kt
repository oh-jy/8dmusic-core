package j5i.spatial8d.feature.ui

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.ImageView

internal class PlayerImageMotion(private val image: ImageView) {
    private var animator: ValueAnimator? = null
    private var originalScaleX = 1f
    private var originalScaleY = 1f
    private var originalTranslationX = 0f
    private var originalTranslationY = 0f
    private var hasOriginalTransform = false
    private var observing = false

    private val scaleObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            if (!animationsEnabled()) stop()
        }
    }

    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) = stop()
    }

    fun start() {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (!image.isAttachedToWindow || !image.isShown || !animationsEnabled()) {
            stop()
            return
        }
        if (animator != null) return
        stop()
        originalScaleX = image.scaleX
        originalScaleY = image.scaleY
        originalTranslationX = image.translationX
        originalTranslationY = image.translationY
        hasOriginalTransform = true
        image.addOnAttachStateChangeListener(attachListener)
        image.context.contentResolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            scaleObserver
        )
        observing = true
        val motion = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 14000L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animation ->
                if (!image.isAttachedToWindow || !image.isShown || !animationsEnabled()) {
                    stop()
                } else {
                    applyAmount(animation.animatedValue as Float)
                }
            }
        }
        animator = motion
        motion.start()
    }

    fun stop() {
        check(Looper.myLooper() == Looper.getMainLooper())
        animator?.cancel()
        animator = null
        if (observing) {
            image.context.contentResolver.unregisterContentObserver(scaleObserver)
            observing = false
        }
        image.removeOnAttachStateChangeListener(attachListener)
        if (hasOriginalTransform) {
            image.scaleX = originalScaleX
            image.scaleY = originalScaleY
            image.translationX = originalTranslationX
            image.translationY = originalTranslationY
            hasOriginalTransform = false
        }
    }

    private fun applyAmount(value: Float) {
        if (!hasOriginalTransform) return
        if (image.drawable == null || image.width <= 0 || image.height <= 0) return
        val zoom = 1f + value * 0.08f
        image.scaleX = originalScaleX * zoom
        image.scaleY = originalScaleY * zoom
        image.translationX = originalTranslationX + image.width * 0.022f * value
        image.translationY = originalTranslationY - image.height * 0.016f * value
    }

    private fun animationsEnabled(): Boolean =
        if (Build.VERSION.SDK_INT >= 26) ValueAnimator.areAnimatorsEnabled()
        else Settings.Global.getFloat(
            image.context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) > 0f
}
