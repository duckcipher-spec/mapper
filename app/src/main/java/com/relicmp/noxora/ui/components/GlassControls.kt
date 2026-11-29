package com.relicmp.noxora.ui.components

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.AppCompatSeekBar
import androidx.core.content.ContextCompat
import com.google.android.material.switchmaterial.SwitchMaterial
import com.relicmp.noxora.R

class GlassCardLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : GlassCardView(context, attrs, defStyleAttr)

class BlobBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AmbientBackdropView(context, attrs, defStyleAttr)

class RingProgressView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : RingProgressButton(context, attrs, defStyleAttr)

class GlassPillButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.buttonStyle
) : AppCompatButton(context, attrs, defStyleAttr) {

    private var primaryAccent: Boolean = false

    init {
        isAllCaps = false
        minHeight = dp(48)
        setPadding(dp(20), dp(10), dp(20), dp(10))
        applyVariant()
    }

    fun setPrimaryAccent(primary: Boolean) {
        primaryAccent = primary
        applyVariant()
    }

    private fun applyVariant() {
        background = ContextCompat.getDrawable(
            context,
            if (primaryAccent) R.drawable.bg_orange_pill_button else R.drawable.bg_glass_pill_button
        )
        setTextColor(
            ContextCompat.getColor(
                context,
                if (primaryAccent) R.color.text_on_accent else R.color.text_primary
            )
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> MotionSpring.scaleTo(this, 0.96f)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> MotionSpring.scaleTo(this, 1f)
        }
        return super.onTouchEvent(event)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}

class GlassChip @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val iconView = ImageView(context)
    private val labelView = TextView(context)
    private var activeState: Boolean = false

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(6), dp(12), dp(6))
        minimumHeight = dp(34)

        val iconParams = LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) }
        iconView.layoutParams = iconParams
        iconView.visibility = View.GONE
        addView(iconView)

        labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        labelView.isSingleLine = true
        addView(labelView)
        setActive(false)
    }

    fun setChipText(text: CharSequence) {
        labelView.text = text
    }

    fun setStatusIcon(@DrawableRes resId: Int?) {
        if (resId == null) {
            iconView.visibility = View.GONE
        } else {
            iconView.setImageResource(resId)
            iconView.visibility = View.VISIBLE
            updateTint()
        }
    }

    fun setActive(active: Boolean) {
        activeState = active
        background = ContextCompat.getDrawable(
            context,
            if (active) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive
        )
        val color = ContextCompat.getColor(
            context,
            if (active) R.color.accent_orange_end else R.color.text_secondary
        )
        labelView.setTextColor(color)
        updateTint()
    }

    private fun updateTint() {
        val color = ContextCompat.getColor(
            context,
            if (activeState) R.color.accent_orange_end else R.color.text_secondary
        )
        iconView.imageTintList = ColorStateList.valueOf(color)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}

class GlassSegmentedControl @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : GlassCardView(context, attrs, defStyleAttr) {

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(4), dp(4), dp(4), dp(4))
    }
    private val buttons = mutableListOf<GlassPillButton>()
    private var selectedIndex: Int = 0
    var onSegmentSelected: ((Int) -> Unit)? = null

    init {
        setPillShape(true)
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun setSegments(labels: List<String>, initialIndex: Int = 0) {
        row.removeAllViews()
        buttons.clear()
        labels.forEachIndexed { index, label ->
            val btn = GlassPillButton(context).apply {
                text = label
                minHeight = dp(40)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                    if (index > 0) marginStart = dp(4)
                }
                setOnClickListener {
                    selectIndex(index, notify = true)
                }
            }
            buttons.add(btn)
            row.addView(btn)
        }
        selectIndex(initialIndex.coerceIn(0, (labels.size - 1).coerceAtLeast(0)), notify = false)
    }

    fun selectIndex(index: Int, notify: Boolean = false) {
        if (index !in buttons.indices) return
        selectedIndex = index
        buttons.forEachIndexed { i, btn ->
            btn.setPrimaryAccent(i == index)
        }
        if (notify) {
            onSegmentSelected?.invoke(index)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}

class GlassListRow @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val iconBadge = ImageView(context)
    private val titleView = TextView(context)
    private val subtitleView = TextView(context)
    private val trailingChip = GlassChip(context)
    private val chevronView = ImageView(context)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(58)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = ContextCompat.getDrawable(context, R.drawable.bg_glass_pill_button)
        isClickable = true
        isFocusable = true

        iconBadge.layoutParams = LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) }
        iconBadge.scaleType = ImageView.ScaleType.CENTER_CROP
        addView(iconBadge)

        val textCol = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        titleView.setTextAppearance(R.style.TextAppearance_Relic_Title)
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        titleView.maxLines = 1
        subtitleView.setTextAppearance(R.style.TextAppearance_Relic_Body)
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        subtitleView.maxLines = 1
        textCol.addView(titleView)
        textCol.addView(subtitleView)
        addView(textCol)

        trailingChip.layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8)
        }
        trailingChip.visibility = View.GONE
        addView(trailingChip)

        chevronView.layoutParams = LayoutParams(dp(20), dp(20)).apply { marginStart = dp(8) }
        chevronView.setImageResource(R.drawable.ic_chevron_right)
        chevronView.contentDescription = null
        addView(chevronView)
    }

    fun bind(
        title: String,
        subtitle: String,
        iconDrawable: Drawable?,
        @DrawableRes fallbackIconRes: Int = R.drawable.ic_gamepad,
        badgeText: String? = null,
        badgeActive: Boolean = false
    ) {
        titleView.text = title
        subtitleView.text = subtitle
        if (iconDrawable != null) {
            iconBadge.setImageDrawable(iconDrawable)
            iconBadge.background = null
            iconBadge.setPadding(0, 0, 0, 0)
            iconBadge.imageTintList = null
        } else {
            iconBadge.setImageResource(fallbackIconRes)
            iconBadge.background = ContextCompat.getDrawable(context, R.drawable.bg_orange_orb)
            val pad = dp(9)
            iconBadge.setPadding(pad, pad, pad, pad)
            iconBadge.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.text_on_accent))
        }
        if (badgeText != null) {
            trailingChip.visibility = View.VISIBLE
            trailingChip.setChipText(badgeText)
            trailingChip.setActive(badgeActive)
        } else {
            trailingChip.visibility = View.GONE
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}

class GlassToggle @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = com.google.android.material.R.attr.switchStyle
) : SwitchMaterial(context, attrs, defStyleAttr) {

    init {
        minHeight = (48 * resources.displayMetrics.density).toInt()
        setTextColor(ContextCompat.getColor(context, R.color.text_primary))
        thumbTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.accent_orange_solid))
        trackTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.accent_orange_tint))
    }
}

class GlassSlider @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.seekBarStyle
) : AppCompatSeekBar(context, attrs, defStyleAttr) {

    init {
        val orange = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.accent_orange_solid))
        progressTintList = orange
        thumbTintList = orange
    }
}

class GlassDialog(context: Context) : Dialog(context, R.style.Widget_Relic_GlassDialog) {
    override fun setContentView(view: View) {
        super.setContentView(view)
        view.scaleX = 0.94f
        view.scaleY = 0.94f
        view.alpha = 0f
        view.post {
            MotionSpring.scaleTo(view, 1f)
            MotionSpring.alphaTo(view, 1f)
        }
    }
}

class FloatingNavRail @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : GlassCardView(context, attrs, defStyleAttr) {

    enum class Destination { HOME, PERMISSIONS, SETTINGS }

    private val rootColumn = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(10), dp(10), dp(10), dp(10))
    }
    private val toggleButton = createOrbButton(R.drawable.ic_nav_collapse, context.getString(R.string.nav_collapse))
    private val destinationsGroup = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }
    }
    private val homeButton = createOrbButton(R.drawable.ic_nav_home, context.getString(R.string.nav_home))
    private val permissionsButton = createOrbButton(R.drawable.ic_nav_shield, context.getString(R.string.nav_permissions))
    private val settingsButton = createOrbButton(R.drawable.ic_nav_settings, context.getString(R.string.nav_settings))

    private var collapsed: Boolean = false
    var onDestinationSelected: ((Destination) -> Unit)? = null

    init {
        setPillShape(true)
        toggleButton.background = ContextCompat.getDrawable(context, R.drawable.bg_glass_pill_button)
        toggleButton.setOnClickListener { toggleCollapse() }

        (permissionsButton.layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
        (settingsButton.layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)

        homeButton.setOnClickListener { selectDestination(Destination.HOME, notify = true) }
        permissionsButton.setOnClickListener { selectDestination(Destination.PERMISSIONS, notify = true) }
        settingsButton.setOnClickListener { selectDestination(Destination.SETTINGS, notify = true) }

        destinationsGroup.addView(homeButton)
        destinationsGroup.addView(permissionsButton)
        destinationsGroup.addView(settingsButton)

        rootColumn.addView(toggleButton)
        rootColumn.addView(destinationsGroup)
        addView(rootColumn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        selectDestination(Destination.HOME, notify = false)
    }

    fun selectDestination(destination: Destination, notify: Boolean = false) {
        updateOrb(homeButton, destination == Destination.HOME)
        updateOrb(permissionsButton, destination == Destination.PERMISSIONS)
        updateOrb(settingsButton, destination == Destination.SETTINGS)
        if (notify) {
            onDestinationSelected?.invoke(destination)
        }
    }

    fun toggleCollapse() {
        collapsed = !collapsed
        if (collapsed) {
            destinationsGroup.visibility = View.GONE
            toggleButton.contentDescription = context.getString(R.string.nav_expand)
            MotionSpring.scaleTo(this, 0.94f)
            MotionSpring.scaleTo(this, 1f)
        } else {
            destinationsGroup.visibility = View.VISIBLE
            destinationsGroup.alpha = 0f
            MotionSpring.alphaTo(destinationsGroup, 1f)
            toggleButton.contentDescription = context.getString(R.string.nav_collapse)
        }
    }

    private fun updateOrb(button: ImageButton, active: Boolean) {
        if (active) {
            button.background = ContextCompat.getDrawable(context, R.drawable.bg_orange_orb)
            button.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.text_on_accent))
            MotionSpring.scaleTo(button, 1.05f)
        } else {
            button.background = null
            button.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.text_secondary))
            MotionSpring.scaleTo(button, 1f)
        }
    }

    private fun createOrbButton(@DrawableRes iconRes: Int, contentDesc: String): ImageButton {
        val pad = dp(12)
        return ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setPadding(pad, pad, pad, pad)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageResource(iconRes)
            contentDescription = contentDesc
            background = null
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
