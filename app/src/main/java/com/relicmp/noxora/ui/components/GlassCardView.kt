package com.relicmp.noxora.ui.components

import android.content.Context
import android.graphics.Outline
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import com.relicmp.noxora.R

open class GlassCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private var cornerRadiusPx: Float = dpToPx(26f)
    private var overlayMode: Boolean = false
    private var pillShape: Boolean = false
    private var blurRadiusPx: Float = 0f
    private var frostedBackdropView: View? = null

    init {
        if (attrs != null) {
            val ta = context.obtainStyledAttributes(attrs, R.styleable.GlassCardView)
            cornerRadiusPx = ta.getDimension(R.styleable.GlassCardView_glassCornerRadius, dpToPx(26f))
            overlayMode = ta.getBoolean(R.styleable.GlassCardView_glassOverlayMode, false)
            pillShape = ta.getBoolean(R.styleable.GlassCardView_glassPillShape, false)
            blurRadiusPx = ta.getDimension(R.styleable.GlassCardView_glassBlurRadius, 0f)
            ta.recycle()
        }
        applyGlassStyle()
    }

    fun setOverlayMode(enabled: Boolean) {
        overlayMode = enabled
        applyGlassStyle()
    }

    fun setPillShape(enabled: Boolean) {
        pillShape = enabled
        applyGlassStyle()
    }

    fun setGlassCornerRadiusDp(dp: Float) {
        cornerRadiusPx = dpToPx(dp)
        invalidateOutline()
    }

    fun setGlassBlurRadiusDp(dp: Float) {
        blurRadiusPx = dpToPx(dp)
        applyBackdropBlurLayer()
    }

    private fun applyGlassStyle() {
        val bgRes = when {
            pillShape -> R.drawable.bg_glass_pill
            overlayMode -> R.drawable.bg_glass_overlay
            else -> R.drawable.bg_glass_card
        }
        background = ContextCompat.getDrawable(context, bgRes)
        elevation = if (overlayMode) dpToPx(12f) else dpToPx(10f)
        outlineAmbientShadowColor = ContextCompat.getColor(context, R.color.glass_shadow)
        outlineSpotShadowColor = ContextCompat.getColor(context, R.color.glass_shadow)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = if (pillShape) minOf(view.width, view.height) / 2f else cornerRadiusPx
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }
        applyBackdropBlurLayer()
    }

    private fun applyBackdropBlurLayer() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurRadiusPx > 0.5f) {
            val layer = frostedBackdropView ?: View(context).also { v ->
                v.background = ContextCompat.getDrawable(context, R.drawable.bg_glass_card)
                v.alpha = 0.45f
                v.isClickable = false
                v.isFocusable = false
                frostedBackdropView = v
                super.addView(v, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
            layer.setRenderEffect(
                RenderEffect.createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP)
            )
            layer.visibility = View.VISIBLE
        } else {
            frostedBackdropView?.let { v ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    v.setRenderEffect(null)
                }
                v.visibility = View.GONE
            }
        }
    }

    protected fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density
}
