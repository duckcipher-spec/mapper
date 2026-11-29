package com.relicmp.noxora.ui.components

import android.provider.Settings
import android.view.View
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

object MotionSpring {

    private const val STIFFNESS = 420f
    private const val DAMPING = 0.78f

    fun animationsEnabled(view: View): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(
                view.context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
        }.getOrDefault(1f)
        return scale > 0f
    }

    fun scaleTo(view: View, target: Float) {
        if (!animationsEnabled(view)) {
            view.scaleX = target
            view.scaleY = target
            return
        }
        SpringAnimation(view, DynamicAnimation.SCALE_X, target).apply {
            spring.stiffness = STIFFNESS
            spring.dampingRatio = DAMPING
            start()
        }
        SpringAnimation(view, DynamicAnimation.SCALE_Y, target).apply {
            spring.stiffness = STIFFNESS
            spring.dampingRatio = DAMPING
            start()
        }
    }

    fun alphaTo(view: View, target: Float) {
        if (!animationsEnabled(view)) {
            view.alpha = target
            return
        }
        SpringAnimation(view, DynamicAnimation.ALPHA, target).apply {
            spring.stiffness = STIFFNESS
            spring.dampingRatio = SpringForce.DAMPING_RATIO_NO_BOUNCY
            start()
        }
    }

    fun translateXTo(view: View, target: Float) {
        if (!animationsEnabled(view)) {
            view.translationX = target
            return
        }
        SpringAnimation(view, DynamicAnimation.TRANSLATION_X, target).apply {
            spring.stiffness = STIFFNESS
            spring.dampingRatio = DAMPING
            start()
        }
    }
}
