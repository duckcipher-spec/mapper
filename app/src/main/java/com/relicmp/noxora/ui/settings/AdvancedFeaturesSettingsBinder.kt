package com.relicmp.noxora.ui.settings

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.LifecycleCoroutineScope
import com.google.android.material.switchmaterial.SwitchMaterial
import com.relicmp.noxora.BuildConfig
import com.relicmp.noxora.core.daemon.AltDaemonLauncher
import com.relicmp.noxora.core.update.GitHubReleaseUpdater
import com.relicmp.noxora.data.model.OverlayCursorConfig
import com.relicmp.noxora.data.repository.ProfileRepository
import com.relicmp.noxora.data.serializer.ProfileImportResult
import com.relicmp.noxora.data.serializer.ProfileSerializer
import com.relicmp.noxora.domain.presets.PresetTemplateId
import com.relicmp.noxora.domain.presets.QuickStartPresetCatalog
import com.relicmp.noxora.domain.qr.ProfileQrCodec
import com.relicmp.noxora.ui.components.GlassCardView
import kotlinx.coroutines.launch

object AdvancedFeaturesSettingsBinder {

    fun attachToProfilesSection(
        context: Context,
        containerView: ViewGroup,
        profileRepository: ProfileRepository,
        serializer: ProfileSerializer,
        scope: LifecycleCoroutineScope,
        onProfileChanged: () -> Unit
    ) {
        val d = context.resources.displayMetrics.density
        val card = GlassCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (12 * d).toInt() }
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * d).toInt()
            setPadding(pad, pad, pad, pad)
        }
        box.addView(TextView(context).apply {
            text = "Preset Cepat, Crosshair, HUD & Fitur Pro"
            textSize = 15f
            setTextColor(0xFFFFFFFF.toInt())
        })

        fun addActionBtn(label: String, onClick: () -> Unit) {
            box.addView(Button(context).apply {
                text = label
                isAllCaps = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (8 * d).toInt() }
                setOnClickListener { onClick() }
            })
        }

        addActionBtn("Terapkan Preset Cepat (FF / PUBG / ML)") {
            val items = PresetTemplateId.entries.map { it.title }.toTypedArray()
            AlertDialog.Builder(context)
                .setTitle("Pilih Preset Siap Pakai")
                .setItems(items) { _, idx ->
                    val tpl = PresetTemplateId.entries[idx]
                    val preset = QuickStartPresetCatalog.buildPreset(tpl)
                    profileRepository.saveProfile(preset)
                    profileRepository.selectActiveProfile(preset.id)
                    onProfileChanged()
                    Toast.makeText(context, "Preset ${tpl.title} diterapkan", Toast.LENGTH_SHORT).show()
                }
                .show()
        }

        addActionBtn("Share / Import Kode Profil (.relic)") {
            val active = profileRepository.activeProfile.value
            val shareCode = active?.let { ProfileQrCodec.encodeShareString(serializer.exportToJson(it)) }.orEmpty()
            val input = EditText(context).apply {
                setText(shareCode)
                hint = "Tempel kode relic://profile/..."
                maxLines = 4
            }
            AlertDialog.Builder(context)
                .setTitle("Share / Import Kode Profil")
                .setView(input)
                .setPositiveButton("Salin Kode") { _, _ ->
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("RelicProfile", shareCode))
                    Toast.makeText(context, "Kode profil disalin", Toast.LENGTH_SHORT).show()
                }
                .setNeutralButton("Import Kode") { _, _ ->
                    val decoded = ProfileQrCodec.decodeShareString(input.text.toString())
                    val imported = decoded?.let { (serializer.importFromJson(it) as? ProfileImportResult.Success)?.profile }
                        ?: QuickStartPresetCatalog.convertExternalJson(input.text.toString())
                    if (imported != null) {
                        val copy = imported.copy(id = "imp-${System.currentTimeMillis()}")
                        profileRepository.saveProfile(copy)
                        profileRepository.selectActiveProfile(copy.id)
                        onProfileChanged()
                        Toast.makeText(context, "Profil diimpor: ${copy.displayName}", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Format kode/JSON tidak valid", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Tutup", null)
                .show()
        }

        addActionBtn("Pengaturan Crosshair, HUD & Stealth") {
            showCrosshairAndHudDialog(context, profileRepository)
        }

        addActionBtn("Sensitivitas Scope (ADS) & Drag-Up Boost") {
            showAdsAndBoostDialog(context, profileRepository, onProfileChanged)
        }

        addActionBtn("Backup Semua Profil ke Documents") {
            val file = QuickStartPresetCatalog.backupProfilesToDocuments(
                context,
                profileRepository.profiles.value,
                serializer
            )
            Toast.makeText(
                context,
                if (file != null) "Backup tersimpan: ${file.name}" else "Gagal menyimpan backup",
                Toast.LENGTH_SHORT
            ).show()
        }

        addActionBtn("Uji Polling Rate & Jitter Mouse") {
            showPollingRateTesterDialog(context)
        }

        addActionBtn("Cek Update APK (GitHub Releases)") {
            scope.launch {
                val res = GitHubReleaseUpdater.checkLatestRelease(BuildConfig.VERSION_NAME)
                res.onSuccess { info ->
                    AlertDialog.Builder(context)
                        .setTitle(if (info.hasUpdate) "Update Tersedia (${info.latestTag})" else "Versi Terbaru (${info.latestTag})")
                        .setMessage("Link APK sesuai ABI perangkat:\n${info.apkDownloadUrl}")
                        .setPositiveButton("Unduh APK") { _, _ ->
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.apkDownloadUrl)))
                        }
                        .setNegativeButton("Tutup", null)
                        .show()
                }.onFailure { err ->
                    Toast.makeText(context, "Gagal cek update: ${err.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        card.addView(box)
        containerView.addView(card)
    }

    fun attachToBatterySection(
        context: Context,
        containerView: ViewGroup,
        profileRepository: ProfileRepository
    ) {
        val d = context.resources.displayMetrics.density
        val card = GlassCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (12 * d).toInt() }
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * d).toInt()
            setPadding(pad, pad, pad, pad)
        }
        box.addView(TextView(context).apply {
            text = "Mode Daemon, Tema & Wizard Pemula"
            textSize = 15f
            setTextColor(0xFFFFFFFF.toInt())
        })
        val rootAvail = AltDaemonLauncher.isRootAvailable()
        val shizukuAvail = AltDaemonLauncher.isShizukuInstalled(context)
        val info = TextView(context).apply {
            text = "Mode Aktif: ${profileRepository.overlayConfig.value.daemonLaunchMode} | Root=$rootAvail | Shizuku=$shizukuAvail"
            textSize = 12f
            setTextColor(0xFFB8C0CC.toInt())
        }
        box.addView(info)

        box.addView(Button(context).apply {
            text = "Ganti Mode Daemon (ADB / Shizuku / Root)"
            isAllCaps = false
            setOnClickListener {
                val modes = arrayOf("ADB", "SHIZUKU", "ROOT")
                AlertDialog.Builder(context)
                    .setTitle("Pilih Mode Peluncuran Daemon")
                    .setItems(modes) { _, idx ->
                        val chosen = modes[idx]
                        profileRepository.updateOverlayConfig { it.copy(daemonLaunchMode = chosen) }
                        info.text = "Mode Aktif: $chosen | Root=$rootAvail | Shizuku=$shizukuAvail"
                    }
                    .show()
            }
        })

        box.addView(Button(context).apply {
            text = "Tema Aksen & Bahasa (ID / EN)"
            isAllCaps = false
            setOnClickListener {
                val options = arrayOf("Amber (Default)", "Cyber Cyan", "Emerald", "Crimson", "Bahasa: ID", "Language: EN")
                AlertDialog.Builder(context)
                    .setTitle("Tema & Bahasa")
                    .setItems(options) { _, idx ->
                        when (idx) {
                            0 -> profileRepository.updateOverlayConfig { it.copy(themeAccentArgb = 0xFFFF8A14.toInt()) }
                            1 -> profileRepository.updateOverlayConfig { it.copy(themeAccentArgb = 0xFF00C2FF.toInt()) }
                            2 -> profileRepository.updateOverlayConfig { it.copy(themeAccentArgb = 0xFF22C55E.toInt()) }
                            3 -> profileRepository.updateOverlayConfig { it.copy(themeAccentArgb = 0xFFEF4444.toInt()) }
                            4 -> profileRepository.updateOverlayConfig { it.copy(languageCode = "id") }
                            5 -> profileRepository.updateOverlayConfig { it.copy(languageCode = "en") }
                        }
                        Toast.makeText(context, "Preferensi disimpan", Toast.LENGTH_SHORT).show()
                    }
                    .show()
            }
        })

        box.addView(Button(context).apply {
            text = "Buka Panduan Setup Pemula (Wizard)"
            isAllCaps = false
            setOnClickListener {
                AlertDialog.Builder(context)
                    .setTitle("Setup Wizard Relic Mouse Pro")
                    .setMessage(
                        "1. Aktifkan Izin Overlay & Aksesibilitas di tab Izin.\n" +
                            "2. Hubungkan Wireless ADB (atau Shizuku/Root) di tab Hosting.\n" +
                            "3. Pilih Game (FF / PUBG / ML) di Home atau terapkan Preset Cepat.\n" +
                            "4. Ketuk area kosong saat Edit Mapping untuk menambah tombol, lalu tekan Edit G untuk masuk mode Aim."
                    )
                    .setPositiveButton("Selesai") { _, _ ->
                        profileRepository.updateOverlayConfig { it.copy(onboardingCompleted = true) }
                    }
                    .show()
            }
        })

        card.addView(box)
        containerView.addView(card)
    }

    private fun showCrosshairAndHudDialog(context: Context, repo: ProfileRepository) {
        val cfg = repo.overlayConfig.value
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * context.resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val swCrosshair = SwitchMaterial(context).apply {
            text = "Aktifkan Crosshair Custom"
            isChecked = cfg.crosshair.enabled
        }
        val swKeystrokes = SwitchMaterial(context).apply {
            text = "Keystroke HUD (Streamer)"
            isChecked = cfg.keystrokeHudEnabled
        }
        val swTelemetry = SwitchMaterial(context).apply {
            text = "Monitor Hz & Latensi Mini"
            isChecked = cfg.telemetryHudEnabled
        }
        val swTimer = SwitchMaterial(context).apply {
            text = "Timer Cooldown / Match Mini"
            isChecked = cfg.matchTimerEnabled
        }
        val swStealth = SwitchMaterial(context).apply {
            text = "Stealth HUD (Auto-Redup)"
            isChecked = cfg.stealthHudEnabled
        }
        listOf(swCrosshair, swKeystrokes, swTelemetry, swTimer, swStealth).forEach { layout.addView(it) }

        val shapes = arrayOf("CROSS_DOT", "DOT", "CROSS", "CIRCLE")
        var selectedShape = cfg.crosshair.shape
        layout.addView(Button(context).apply {
            text = "Bentuk Crosshair: $selectedShape"
            isAllCaps = false
            setOnClickListener {
                val nextIdx = (shapes.indexOf(selectedShape) + 1) % shapes.size
                selectedShape = shapes[nextIdx]
                text = "Bentuk Crosshair: $selectedShape"
            }
        })

        AlertDialog.Builder(context)
            .setTitle("Crosshair & HUD Overlay")
            .setView(layout)
            .setPositiveButton("Simpan") { _, _ ->
                repo.updateOverlayConfig { cur: OverlayCursorConfig ->
                    cur.copy(
                        crosshair = cur.crosshair.copy(enabled = swCrosshair.isChecked, shape = selectedShape),
                        keystrokeHudEnabled = swKeystrokes.isChecked,
                        telemetryHudEnabled = swTelemetry.isChecked,
                        matchTimerEnabled = swTimer.isChecked,
                        stealthHudEnabled = swStealth.isChecked
                    )
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showAdsAndBoostDialog(
        context: Context,
        repo: ProfileRepository,
        onProfileChanged: () -> Unit
    ) {
        val active = repo.activeProfile.value ?: return
        val vc = active.viewConfig
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * context.resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        var adsMult = vc.adsSensitivityMultiplier
        var yBoost = vc.yDragBoost
        val tvAds = TextView(context).apply { text = "Pengali Sensitivitas Scope (ADS): ${String.format("%.2fx", adsMult)}" }
        val seekAds = SeekBar(context).apply {
            max = 150
            progress = ((adsMult - 0.1f) * 100).toInt().coerceIn(0, 150)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    adsMult = 0.1f + p / 100f
                    tvAds.text = "Pengali Sensitivitas Scope (ADS): ${String.format("%.2fx", adsMult)}"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        val tvBoost = TextView(context).apply { text = "Y-Axis Drag Headshot Boost: ${String.format("%.2fx", yBoost)}" }
        val seekBoost = SeekBar(context).apply {
            max = 200
            progress = ((yBoost - 0.5f) * 100).toInt().coerceIn(0, 200)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    yBoost = 0.5f + p / 100f
                    tvBoost.text = "Y-Axis Drag Headshot Boost: ${String.format("%.2fx", yBoost)}"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        layout.addView(tvAds)
        layout.addView(seekAds)
        layout.addView(tvBoost)
        layout.addView(seekBoost)

        AlertDialog.Builder(context)
            .setTitle("ADS Multiplier & Drag Boost")
            .setView(layout)
            .setPositiveButton("Terapkan") { _, _ ->
                repo.saveProfile(active.copy(viewConfig = vc.copy(adsSensitivityMultiplier = adsMult, yDragBoost = yBoost)))
                onProfileChanged()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showPollingRateTesterDialog(context: Context) {
        var events = 0
        var windowStart = System.nanoTime()
        val tv = TextView(context).apply {
            text = "Gerakkan mouse di area ini untuk mengukur Polling Rate (Hz)..."
            val pad = (24 * context.resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        tv.setOnGenericMotionListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
                events++
                val now = System.nanoTime()
                val elapsed = (now - windowStart) / 1_000_000_000.0
                if (elapsed >= 0.5) {
                    val hz = (events / elapsed).toInt()
                    tv.text = "Polling Rate Terukur: ~$hz Hz\nDelta Terakhir: (${String.format("%.1f", ev.x)}, ${String.format("%.1f", ev.y)})"
                    events = 0
                    windowStart = now
                }
                true
            } else {
                false
            }
        }
        AlertDialog.Builder(context)
            .setTitle("Tester Polling Rate Mouse")
            .setView(tv)
            .setPositiveButton("Tutup", null)
            .show()
    }
}

