package com.relicmp.noxora.core.display

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.switchmaterial.SwitchMaterial
import com.relicmp.noxora.R
import com.relicmp.noxora.domain.display.DisplayPresetId
import com.relicmp.noxora.domain.display.DisplayProfilePresetData
import com.relicmp.noxora.domain.display.DisplaySafetyValidator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class DisplayControlsBinder(
    private val context: Context,
    private val root: View,
    private val displayManager: DisplayOverrideManager,
    private val scope: CoroutineScope,
    private val isGameInForeground: () -> Boolean,
    private val currentProfilePresetProvider: () -> DisplayProfilePresetData,
    private val onProfilePresetChanged: (DisplayProfilePresetData) -> Unit
) {
    private val tvBadge: TextView = root.findViewById(R.id.tv_display_state_badge)
    private val tvOriginal: TextView = root.findViewById(R.id.tv_display_original_metrics)
    private val tvActive: TextView = root.findViewById(R.id.tv_display_active_metrics)
    private val bannerConfirm: LinearLayout = root.findViewById(R.id.banner_display_confirm)
    private val tvConfirmCountdown: TextView = root.findViewById(R.id.tv_display_confirm_countdown)
    private val btnConfirm: Button = root.findViewById(R.id.btn_display_confirm)
    private val btnRevertNow: Button = root.findViewById(R.id.btn_display_revert_now)
    private val bannerGameWarn: LinearLayout = root.findViewById(R.id.banner_display_game_warning)
    private val btnWarnProceed: Button = root.findViewById(R.id.btn_display_warn_proceed)
    private val btnWarnCancel: Button = root.findViewById(R.id.btn_display_warn_cancel)
    private val rowPresets1: LinearLayout = root.findViewById(R.id.row_display_presets_1)
    private val rowPresets2: LinearLayout = root.findViewById(R.id.row_display_presets_2)
    private val rowCustomWh: LinearLayout = root.findViewById(R.id.row_display_custom_wh)
    private val etCustomW: EditText = root.findViewById(R.id.et_display_custom_w)
    private val etCustomH: EditText = root.findViewById(R.id.et_display_custom_h)
    private val tvDensityVal: TextView = root.findViewById(R.id.tv_display_density_val)
    private val btnDensityOriginal: Button = root.findViewById(R.id.btn_display_density_original)
    private val seekDensity: SeekBar = root.findViewById(R.id.seek_display_density)
    private val switchRestoreOnExit: SwitchMaterial = root.findViewById(R.id.switch_display_restore_on_exit)
    private val switchApplyOnLaunch: SwitchMaterial = root.findViewById(R.id.switch_display_apply_on_launch)
    private val btnApply: Button = root.findViewById(R.id.btn_display_apply)
    private val btnRestore: Button = root.findViewById(R.id.btn_display_restore)
    private val tvFeedback: TextView = root.findViewById(R.id.tv_display_feedback)

    private var selectedPreset: DisplayPresetId = DisplayPresetId.ORIGINAL
    private var selectedDensityDpi: Int = 0
    private var bindingSilently = false

    fun initialize() {
        syncFromProfilePreset(currentProfilePresetProvider())

        btnConfirm.setOnClickListener {
            scope.launch { displayManager.confirmOverride() }
        }
        btnRevertNow.setOnClickListener {
            scope.launch { displayManager.restoreOriginal("Pengguna membatalkan konfirmasi") }
        }
        btnWarnCancel.setOnClickListener {
            bannerGameWarn.visibility = View.GONE
        }
        btnWarnProceed.setOnClickListener {
            bannerGameWarn.visibility = View.GONE
            executeApplyNow()
        }
        btnDensityOriginal.setOnClickListener {
            selectedDensityDpi = 0
            updateDensityUi(displayManager.uiState.value)
            persistProfilePreset()
        }
        seekDensity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (bindingSilently || !fromUser) return
                selectedDensityDpi = MIN_SLIDER_DPI + progress * STEP_DPI
                updateDensityUi(displayManager.uiState.value)
                persistProfilePreset()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        switchRestoreOnExit.setOnCheckedChangeListener { _, checked ->
            if (!bindingSilently) {
                displayManager.setRestoreOnGameExit(checked)
            }
        }
        switchApplyOnLaunch.setOnCheckedChangeListener { _, _ ->
            if (!bindingSilently) {
                persistProfilePreset()
            }
        }
        btnApply.setOnClickListener {
            persistProfilePreset()
            if (isGameInForeground() && selectedPreset != DisplayPresetId.ORIGINAL) {
                bannerGameWarn.visibility = View.VISIBLE
            } else {
                bannerGameWarn.visibility = View.GONE
                executeApplyNow()
            }
        }
        btnRestore.setOnClickListener {
            bannerGameWarn.visibility = View.GONE
            selectedPreset = DisplayPresetId.ORIGINAL
            selectedDensityDpi = 0
            persistProfilePreset()
            scope.launch { displayManager.restoreOriginal("Tombol Kembalikan Asli") }
        }

        renderPresetPills()
        render(displayManager.uiState.value)
    }

    fun syncFromProfilePreset(presetData: DisplayProfilePresetData) {
        bindingSilently = true
        selectedPreset = DisplayPresetId.fromId(presetData.presetId)
        selectedDensityDpi = presetData.densityDpi
        if (presetData.customWidth > 0) {
            etCustomW.setText(presetData.customWidth.toString())
        }
        if (presetData.customHeight > 0) {
            etCustomH.setText(presetData.customHeight.toString())
        }
        if (switchApplyOnLaunch.isChecked != presetData.applyOnLaunch) {
            switchApplyOnLaunch.isChecked = presetData.applyOnLaunch
        }
        rowCustomWh.visibility = if (selectedPreset == DisplayPresetId.CUSTOM) View.VISIBLE else View.GONE
        bindingSilently = false
        renderPresetPills()
        updateDensityUi(displayManager.uiState.value)
    }

    fun render(state: DisplayOverrideUiState) {
        bindingSilently = true
        tvBadge.text = context.getString(
            if (state.isOverridden) R.string.display_badge_overridden else R.string.display_badge_original
        )
        tvBadge.background = ContextCompat.getDrawable(
            context,
            if (state.isOverridden) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive
        )
        tvBadge.setTextColor(
            ContextCompat.getColor(
                context,
                if (state.isOverridden) R.color.accent_orange_end else R.color.text_secondary
            )
        )
        tvOriginal.text = context.getString(
            R.string.display_metrics_original,
            state.originalWidth,
            state.originalHeight,
            state.originalDensity
        )
        tvActive.text = context.getString(
            R.string.display_metrics_active,
            state.activeWidth,
            state.activeHeight,
            state.activeDensity,
            state.smallestWidthDp
        )
        if (state.pendingConfirmSeconds > 0) {
            bannerConfirm.visibility = View.VISIBLE
            tvConfirmCountdown.text = context.getString(
                R.string.display_confirm_prompt,
                state.pendingConfirmSeconds
            )
        } else {
            bannerConfirm.visibility = View.GONE
        }
        if (switchRestoreOnExit.isChecked != state.restoreOnGameExit) {
            switchRestoreOnExit.isChecked = state.restoreOnGameExit
        }
        updateDensityUi(state)
        val feedback = state.errorMessage ?: state.statusMessage
        tvFeedback.text = feedback
        tvFeedback.setTextColor(
            ContextCompat.getColor(
                context,
                if (state.errorMessage != null) R.color.accent_orange_end else R.color.text_secondary
            )
        )
        bindingSilently = false
    }

    private fun renderPresetPills() {
        rowPresets1.removeAllViews()
        rowPresets2.removeAllViews()
        val firstRow = listOf(
            DisplayPresetId.ORIGINAL,
            DisplayPresetId.PCT_90,
            DisplayPresetId.PCT_80,
            DisplayPresetId.PCT_70
        )
        val secondRow = listOf(
            DisplayPresetId.PCT_60,
            DisplayPresetId.PCT_50,
            DisplayPresetId.CUSTOM
        )
        firstRow.forEachIndexed { idx, preset ->
            rowPresets1.addView(buildPresetPill(preset, idx > 0))
        }
        secondRow.forEachIndexed { idx, preset ->
            rowPresets2.addView(buildPresetPill(preset, idx > 0))
        }
    }

    private fun buildPresetPill(preset: DisplayPresetId, addStartMargin: Boolean): Button {
        val active = preset == selectedPreset
        val density = context.resources.displayMetrics.density
        return Button(context, null, 0, R.style.Widget_Relic_GlassPillButton).apply {
            text = preset.label
            textSize = 11f
            minHeight = (40 * density).toInt()
            setPadding((6 * density).toInt(), 0, (6 * density).toInt(), 0)
            background = ContextCompat.getDrawable(
                context,
                if (active) R.drawable.bg_orange_pill_button else R.drawable.bg_glass_pill_button
            )
            setTextColor(
                ContextCompat.getColor(
                    context,
                    if (active) R.color.text_on_accent else R.color.text_primary
                )
            )
            layoutParams = LinearLayout.LayoutParams(
                0,
                (40 * density).toInt(),
                1f
            ).apply {
                if (addStartMargin) marginStart = (6 * density).toInt()
            }
            setOnClickListener {
                selectedPreset = preset
                rowCustomWh.visibility = if (preset == DisplayPresetId.CUSTOM) View.VISIBLE else View.GONE
                val st = displayManager.uiState.value
                if (preset == DisplayPresetId.ORIGINAL) {
                    selectedDensityDpi = 0
                } else if (preset != DisplayPresetId.CUSTOM) {
                    val (w, h) = DisplaySafetyValidator.computePresetDimensions(
                        st.originalWidth,
                        st.originalHeight,
                        preset
                    )
                    selectedDensityDpi = DisplaySafetyValidator.computeSafeProportionalDensity(
                        st.originalWidth,
                        st.originalHeight,
                        st.originalDensity,
                        w,
                        h
                    )
                } else if (etCustomW.text.isNullOrBlank() || etCustomH.text.isNullOrBlank()) {
                    val (w, h) = DisplaySafetyValidator.computePresetDimensions(
                        st.originalWidth,
                        st.originalHeight,
                        DisplayPresetId.PCT_80
                    )
                    etCustomW.setText(w.toString())
                    etCustomH.setText(h.toString())
                }
                renderPresetPills()
                updateDensityUi(st)
                persistProfilePreset()
            }
        }
    }

    private fun updateDensityUi(state: DisplayOverrideUiState) {
        val effective = if (selectedDensityDpi <= 0) state.originalDensity else selectedDensityDpi
        val prevSilent = bindingSilently
        bindingSilently = true
        seekDensity.progress = ((effective - MIN_SLIDER_DPI) / STEP_DPI).coerceIn(0, seekDensity.max)
        bindingSilently = prevSilent
        tvDensityVal.text = if (selectedDensityDpi <= 0) {
            context.getString(R.string.display_density_original_label, state.originalDensity)
        } else {
            context.getString(R.string.display_density_custom_label, selectedDensityDpi)
        }
        val origSelected = selectedDensityDpi <= 0
        btnDensityOriginal.background = ContextCompat.getDrawable(
            context,
            if (origSelected) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive
        )
        btnDensityOriginal.setTextColor(
            ContextCompat.getColor(
                context,
                if (origSelected) R.color.accent_orange_end else R.color.text_secondary
            )
        )
    }

    private fun executeApplyNow() {
        val customW = etCustomW.text.toString().trim().toIntOrNull() ?: 0
        val customH = etCustomH.text.toString().trim().toIntOrNull() ?: 0
        scope.launch {
            displayManager.applyPreset(
                preset = selectedPreset,
                customWidth = customW,
                customHeight = customH,
                densityDpi = selectedDensityDpi,
                confirmTimeoutSec = DisplayOverrideManager.DEFAULT_CONFIRM_TIMEOUT_SEC
            )
        }
    }

    private fun persistProfilePreset() {
        val customW = etCustomW.text.toString().trim().toIntOrNull() ?: 0
        val customH = etCustomH.text.toString().trim().toIntOrNull() ?: 0
        onProfilePresetChanged(
            DisplayProfilePresetData(
                presetId = selectedPreset.id,
                customWidth = customW,
                customHeight = customH,
                densityDpi = selectedDensityDpi,
                applyOnLaunch = switchApplyOnLaunch.isChecked
            )
        )
    }

    companion object {
        private const val MIN_SLIDER_DPI = 160
        private const val STEP_DPI = 10
    }
}
