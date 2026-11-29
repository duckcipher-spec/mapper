package com.relicmp.noxora.core.overlay

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.relicmp.noxora.R
import com.relicmp.noxora.data.model.ViewConfigData
import com.relicmp.noxora.domain.filter.ViewCurveCalculator
import com.relicmp.noxora.domain.validator.KeyCodeFormatter
import kotlin.math.roundToInt

class OverlayViewConfigBinder(
    private val context: Context,
    private val root: View,
    private val currentConfigProvider: () -> ViewConfigData,
    private val onConfigChanged: (ViewConfigData) -> Unit,
    private val onRequestEditGKeyCapture: () -> Unit,
    private val onToggleEditGNow: () -> Unit
) {
    private val tvPreview = root.findViewById<TextView>(R.id.tv_view_live_preview)
    private val tvSensX = root.findViewById<TextView>(R.id.tv_view_sens_x)
    private val seekSensX = root.findViewById<SeekBar>(R.id.seek_view_sens_x)
    private val tvSensY = root.findViewById<TextView>(R.id.tv_view_sens_y)
    private val seekSensY = root.findViewById<SeekBar>(R.id.seek_view_sens_y)
    private val tvAccel = root.findViewById<TextView>(R.id.tv_view_accel)
    private val seekAccel = root.findViewById<SeekBar>(R.id.seek_view_accel)
    private val tvCutoff = root.findViewById<TextView>(R.id.tv_view_cutoff)
    private val seekCutoff = root.findViewById<SeekBar>(R.id.seek_view_cutoff)
    private val tvBeta = root.findViewById<TextView>(R.id.tv_view_beta)
    private val seekBeta = root.findViewById<SeekBar>(R.id.seek_view_beta)
    private val tvAimAssist = root.findViewById<TextView>(R.id.tv_view_aim_assist)
    private val seekAimAssist = root.findViewById<SeekBar>(R.id.seek_view_aim_assist)
    private val switchAimPc = root.findViewById<SwitchMaterial>(R.id.switch_view_aim_pc)
    private val switchAntiStutter = root.findViewById<SwitchMaterial>(R.id.switch_view_anti_stutter)
    private val tvJoyExcl = root.findViewById<TextView>(R.id.tv_view_joy_excl)
    private val seekJoyExcl = root.findViewById<SeekBar>(R.id.seek_view_joy_excl)
    private val tvEditGOffset = root.findViewById<TextView>(R.id.tv_view_edit_g_slider)
    private val seekEditGOffset = root.findViewById<SeekBar>(R.id.seek_view_edit_g_slider)
    private val btnEditGKey = root.findViewById<Button>(R.id.btn_view_edit_g_key)
    private val btnEditGToggle = root.findViewById<Button>(R.id.btn_view_edit_g_toggle)

    private var suppressCallbacks = false

    fun initialize() {
        seekSensX.setOnSeekBarChangeListener(seekListener { p ->
            val v = (p / 10f).coerceIn(0f, 10f)
            update { it.copy(sensitivityX = v) }
        })
        seekSensY.setOnSeekBarChangeListener(seekListener { p ->
            val v = (p / 10f).coerceIn(0f, 10f)
            update { it.copy(sensitivityY = v) }
        })
        seekAccel.setOnSeekBarChangeListener(seekListener { p ->
            val v = (p * 0.05f).coerceIn(0f, 2f)
            update { it.copy(acceleration = v) }
        })
        seekCutoff.setOnSeekBarChangeListener(seekListener { p ->
            val v = (0.2f + p * 0.1f).coerceIn(0.2f, 8.0f)
            update { it.copy(antiJitterMinCutoff = v) }
        })
        seekBeta.setOnSeekBarChangeListener(seekListener { p ->
            val v = (p * 0.005f).coerceIn(0f, 0.20f)
            update { it.copy(antiJitterBeta = v) }
        })
        seekAimAssist.setOnSeekBarChangeListener(seekListener { p ->
            val v = (p / 100f).coerceIn(0f, 1f)
            update { it.copy(aimAssistStrength = v) }
        })
        seekJoyExcl.setOnSeekBarChangeListener(seekListener { p ->
            val v = ((20 + p) / 100f).coerceIn(0.20f, 0.55f)
            update { it.copy(joystickExclusionX = v) }
        })
        seekEditGOffset.setOnSeekBarChangeListener(seekListener { p ->
            val v = (p / 100f).coerceIn(0f, 1f)
            update { it.copy(editGHiddenOffset = v) }
        })
        switchAimPc.setOnCheckedChangeListener { _, checked ->
            if (!suppressCallbacks) update { it.copy(aimPcEnabled = checked) }
        }
        switchAntiStutter.setOnCheckedChangeListener { _, checked ->
            if (!suppressCallbacks) update { it.copy(antiStutterEnabled = checked) }
        }
        btnEditGKey.setOnClickListener { onRequestEditGKeyCapture() }
        btnEditGToggle.setOnClickListener { onToggleEditGNow() }
        render(currentConfigProvider())
    }

    fun render(cfg: ViewConfigData, capturingEditG: Boolean = false) {
        suppressCallbacks = true
        seekSensX.progress = (cfg.sensitivityX * 10f).roundToInt().coerceIn(0, 100)
        seekSensY.progress = (cfg.sensitivityY * 10f).roundToInt().coerceIn(0, 100)
        seekAccel.progress = (cfg.acceleration / 0.05f).roundToInt().coerceIn(0, 40)
        seekCutoff.progress = ((cfg.antiJitterMinCutoff - 0.2f) * 10f).roundToInt().coerceIn(0, 78)
        seekBeta.progress = (cfg.antiJitterBeta / 0.005f).roundToInt().coerceIn(0, 40)
        seekAimAssist.progress = (cfg.aimAssistStrength * 100f).roundToInt().coerceIn(0, 100)
        seekJoyExcl.progress = ((cfg.joystickExclusionX * 100f).roundToInt() - 20).coerceIn(0, 35)
        seekEditGOffset.progress = (cfg.editGHiddenOffset * 100f).roundToInt().coerceIn(0, 100)
        switchAimPc.isChecked = cfg.aimPcEnabled
        switchAntiStutter.isChecked = cfg.antiStutterEnabled
        suppressCallbacks = false

        val gainX = ViewCurveCalculator.mapSensitivityCurve(cfg.sensitivityX)
        val gainY = ViewCurveCalculator.mapSensitivityCurve(cfg.sensitivityY)
        tvSensX.text = context.getString(R.string.view_sens_x, cfg.sensitivityX, gainX)
        tvSensY.text = context.getString(R.string.view_sens_y, cfg.sensitivityY, gainY)
        tvAccel.text = context.getString(R.string.view_accel, cfg.acceleration)
        tvCutoff.text = context.getString(R.string.view_cutoff, cfg.antiJitterMinCutoff)
        tvBeta.text = context.getString(R.string.view_beta, cfg.antiJitterBeta)
        tvAimAssist.text = context.getString(R.string.view_aim_assist, (cfg.aimAssistStrength * 100f).roundToInt())
        tvJoyExcl.text = context.getString(R.string.view_joy_exclusion, (cfg.joystickExclusionX * 100f).roundToInt())
        tvEditGOffset.text = context.getString(R.string.view_edit_g_slider, (cfg.editGHiddenOffset * 100f).roundToInt())
        btnEditGKey.text = if (capturingEditG) {
            context.getString(R.string.node_capture_prompt)
        } else {
            context.getString(R.string.view_edit_g_key, KeyCodeFormatter.labelFor(cfg.editGKeyCode))
        }
        tvPreview.text = String.format(
            "X:%.1f(%.2fx) • Y:%.1f(%.2fx) • Accel:%.2f • 1Euro:%.1f/%.3f • AimPC:%s • AntiStutter:%s",
            cfg.sensitivityX,
            gainX,
            cfg.sensitivityY,
            gainY,
            cfg.acceleration,
            cfg.antiJitterMinCutoff,
            cfg.antiJitterBeta,
            if (cfg.aimPcEnabled) "ON" else "OFF",
            if (cfg.antiStutterEnabled) "ON" else "OFF"
        )
    }

    private fun update(transform: (ViewConfigData) -> ViewConfigData) {
        val next = transform(currentConfigProvider())
        onConfigChanged(next)
        render(next)
    }

    private fun seekListener(onChange: (Int) -> Unit): SeekBar.OnSeekBarChangeListener {
        return object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !suppressCallbacks) onChange(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        }
    }
}
