package j5i.spatial8d.feature.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.ImageView
import kotlin.random.Random

internal enum class PlayerImageTransition { FADE, SLIDE, ZOOM }

internal fun nextPlayerImageTransition(): PlayerImageTransition = when (Random.nextInt(3)) {
    0 -> PlayerImageTransition.FADE
    1 -> PlayerImageTransition.SLIDE
    else -> PlayerImageTransition.ZOOM
}

internal fun animatePlayerImageChange(
    outgoing: ImageView, incoming: ImageView, transition: PlayerImageTransition, onEnd: () -> Unit
) {
    incoming.animate().cancel()
    outgoing.animate().cancel()
    incoming.alpha = 0f
    incoming.scaleX = 1f
    incoming.scaleY = 1f
    incoming.translationX = 0f
    incoming.visibility = ImageView.VISIBLE

    val duration = 420L
    val interpolator = AccelerateDecelerateInterpolator()
    val incomingAnimators = mutableListOf<Animator>(
        ObjectAnimator.ofFloat(incoming, "alpha", 0f, 1f).apply { this.duration = duration }
    )
    val outgoingAnimators = mutableListOf<Animator>(
        ObjectAnimator.ofFloat(outgoing, "alpha", 1f, 0f).apply { this.duration = duration }
    )
    when (transition) {
        PlayerImageTransition.FADE -> Unit
        PlayerImageTransition.SLIDE -> {
            val distance = incoming.width.toFloat().coerceAtLeast(1f) * .18f
            incomingAnimators += ObjectAnimator.ofFloat(incoming, "translationX", distance, 0f)
            outgoingAnimators += ObjectAnimator.ofFloat(outgoing, "translationX", 0f, -distance)
        }
        PlayerImageTransition.ZOOM -> {
            incomingAnimators += ObjectAnimator.ofFloat(incoming, "scaleX", 1.12f, 1f)
            incomingAnimators += ObjectAnimator.ofFloat(incoming, "scaleY", 1.12f, 1f)
            outgoingAnimators += ObjectAnimator.ofFloat(outgoing, "scaleX", 1f, 1.06f)
            outgoingAnimators += ObjectAnimator.ofFloat(outgoing, "scaleY", 1f, 1.06f)
        }
    }
    (incomingAnimators + outgoingAnimators).forEach { it.interpolator = interpolator; it.duration = duration }
    AnimatorSet().apply {
        playTogether(incomingAnimators + outgoingAnimators)
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                outgoing.visibility = ImageView.INVISIBLE
                outgoing.alpha = 1f
                outgoing.translationX = 0f
                outgoing.scaleX = 1f
                outgoing.scaleY = 1f
                onEnd()
            }
            override fun onAnimationCancel(animation: Animator) = onEnd()
        })
        start()
    }
}
