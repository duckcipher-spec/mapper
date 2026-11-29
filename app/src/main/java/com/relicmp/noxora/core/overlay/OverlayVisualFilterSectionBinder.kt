package com.relicmp.noxora.core.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.switchmaterial.SwitchMaterial
import com.relicmp.noxora.R
import com.relicmp.noxora.data.model.VisualFilterConfigData
import com.relicmp.noxora.domain.filter.VisualFilterPresetRegistry

class OverlayVisualFilterSectionBinder(
    private val context: Context,
    private val root: View,
    private val currentConfigProvider: () -> VisualFilterConfigData,
    private val onConfigChanged: (VisualFilterConfigData) -> Unit
) {
    private val tabMapping = root.findViewById<Button>(R.id.tab_overlay_mapping)
    private val tabFilter = root.findViewById<Button>(R.id.tab_overlay_filter)
    private val sectionMapping = root.findViewById<LinearLayout>(R.id.section_overlay_mapping)
    private val sectionFilter = root.findViewById<LinearLayout>(R.id.section_overlay_filter)

    private val switchEnabled = root.findViewById<SwitchMaterial>(R.id.switch_filter_enabled)
    private val previewBanner = root.findViewById<LinearLayout>(R.id.preview_filter_banner)
    private val tvPreviewTitle = root.findViewById<TextView>(R.id.tv_filter_preview_title)
    private val tvPreviewDesc = root.findViewById<TextView>(R.id.tv_filter_preview_desc)
    private val containerPresets = root.findViewById<LinearLayout>(R.id.container_filter_presets)
    private val tvIntensityVal = root.findViewById<TextView>(R.id.tv_filter_intensity_val)
    private val seekIntensity = root.findViewById<SeekBar>(R.id.seek_filter_intensity)

    private var showingFilterTab = false
    private var suppressSwitchCallback = false
    private var suppressSeekCallback = false

    fun initialize() {
        tabMapping.setOnClickListener { selectTab(filterTab = false) }
        tabFilter.setOnClickListener { selectTab(filterTab = true) }

        switchEnabled.setOnCheckedChangeListener { _, checked ->
            if (suppressSwitchCallback) return@setOnCheckedChangeListener
            val current = currentConfigProvider()
            val nextPreset = if (checked && current.presetId == VisualFilterPresetRegistry.ID_NONE) {
                VisualFilterPresetRegistry.ID_BRIGHT
            } else {
                current.presetId
            }
            val updated = current.copy(enabled = checked, presetId = nextPreset)
            onConfigChanged(updated)
            render(updated)
        }

        seekIntensity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || suppressSeekCallback) return
                val clamped = progress.coerceIn(0, 100)
                val updated = currentConfigProvider().copy(intensity = clamped)
                onConfigChanged(updated)
                render(updated)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        selectTab(filterTab = false)
        render(currentConfigProvider())
    }

    fun selectTab(filterTab: Boolean) {
        showingFilterTab = filterTab
        sectionMapping.visibility = if (filterTab) View.GONE else View.VISIBLE
        sectionFilter.visibility = if (filterTab) View.VISIBLE else View.GONE
        applyTabPillStyle(tabMapping, active = !filterTab)
        applyTabPillStyle(tabFilter, active = filterTab)
        if (filterTab) {
            render(currentConfigProvider())
        }
    }

    fun render(config: VisualFilterConfigData) {
        val spec = VisualFilterPresetRegistry.findById(config.presetId)
        val clampedIntensity = config.intensity.coerceIn(0, 100)

        suppressSwitchCallback = true
        switchEnabled.isChecked = config.enabled
        suppressSwitchCallback = false

        suppressSeekCallback = true
        seekIntensity.progress = clampedIntensity
        suppressSeekCallback = false

        tvIntensityVal.text = context.getString(R.string.filter_intensity_label, clampedIntensity)

        val isActiveVisual = config.enabled && spec.id != VisualFilterPresetRegistry.ID_NONE && clampedIntensity > 0
        tvPreviewTitle.text = if (isActiveVisual) {
            "${spec.label} • $clampedIntensity%"
        } else {
            "${spec.label} (Nonaktif)"
        }
        tvPreviewDesc.text = spec.description

        val radiusPx = 14f * context.resources.displayMetrics.density
        val bannerBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(spec.previewStartArgb, spec.previewEndArgb)
        ).apply {
            cornerRadius = radiusPx
            setStroke(
                (1.5f * context.resources.displayMetrics.density).toInt(),
                if (isActiveVisual) {
                    ContextCompat.getColor(context, R.color.accent_orange_solid)
                } else {
                    ContextCompat.getColor(context, R.color.glass_stroke_overlay)
                }
            )
            alpha = if (isActiveVisual) 245 else 150
        }
        previewBanner.background = bannerBg

        val darkBanner = spec.id == VisualFilterPresetRegistry.ID_DARK ||
            spec.id == VisualFilterPresetRegistry.ID_RAIN ||
            spec.id == VisualFilterPresetRegistry.ID_SUNSET
        val titleColor = if (darkBanner && isActiveVisual) Color.WHITE else ContextCompat.getColor(context, R.color.text_primary)
        val descColor = if (darkBanner && isActiveVisual) 0xE6FFFFFF.toInt() else ContextCompat.getColor(context, R.color.text_secondary)
        tvPreviewTitle.setTextColor(titleColor)
        tvPreviewDesc.setTextColor(descColor)

        renderPresetPills(config)
    }

    private fun renderPresetPills(config: VisualFilterConfigData) {
        containerPresets.removeAllViews()
        val density = context.resources.displayMetrics.density
        val minTouchPx = (48 * density).toInt()
        val marginTopPx = (6 * density).toInt()
        val padHPx = (14 * density).toInt()

        for (preset in VisualFilterPresetRegistry.presets) {
            val isSelected = (preset.id == config.presetId)
            val btn = Button(context, null, 0, R.style.Widget_Relic_GlassPillButton).apply {
                text = preset.label
                minHeight = minTouchPx
                isAllCaps = false
                setPadding(padHPx, 0, padHPx, 0)
                background = ContextCompat.getDrawable(
                    context,
                    if (isSelected) R.drawable.bg_orange_pill_button else R.drawable.bg_glass_pill_button
                )
                setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (isSelected) R.color.text_on_accent else R.color.text_primary
                    )
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    minTouchPx
                ).apply {
                    topMargin = marginTopPx
                }
                setOnClickListener {
                    val current = currentConfigProvider()
                    val nextEnabled = if (preset.id == VisualFilterPresetRegistry.ID_NONE) {
                        false
                    } else {
                        true
                    }
                    val updated = current.copy(
                        enabled = nextEnabled,
                        presetId = preset.id
                    )
                    onConfigChanged(updated)
                    render(updated)
                }
            }
            containerPresets.addView(btn)
        }
    }

    private fun applyTabPillStyle(button: Button, active: Boolean) {
        button.background = ContextCompat.getDrawable(
            context,
            if (active) R.drawable.bg_orange_pill_button else R.drawable.bg_glass_pill_button
        )
        button.setTextColor(
            ContextCompat.getColor(
                context,
                if (active) R.color.text_on_accent else R.color.text_primary
            )
        )
    }
}
