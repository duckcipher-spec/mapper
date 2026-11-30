package com.relicmp.noxora.ui.home

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.hardware.input.InputManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.provider.Settings
import android.text.format.DateUtils
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.LifecycleCoroutineScope
import com.relicmp.noxora.BuildConfig
import com.relicmp.noxora.R
import com.relicmp.noxora.RelicApplication
import com.relicmp.noxora.core.service.RelicForegroundService
import com.relicmp.noxora.core.update.GitHubReleaseUpdater
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.serializer.ProfileImportResult
import com.relicmp.noxora.domain.display.DisplayPresetId
import com.relicmp.noxora.domain.presets.PresetTemplateId
import com.relicmp.noxora.domain.presets.QuickStartPresetCatalog
import com.relicmp.noxora.domain.qr.ProfileQrCodec
import com.relicmp.noxora.ui.components.GlassCardView
import com.relicmp.noxora.ui.components.GlassDialog
import com.relicmp.noxora.ui.main.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class HomeGenreFilter(val label: String) {
    ALL("Semua"),
    FPS_BR("FPS / BR"),
    MOBA("MOBA"),
    RPG("RPG")
}

class HomeFeatureController(
    private val context: Context,
    private val scope: LifecycleCoroutineScope,
    private val onProfilesRefresh: () -> Unit,
    private val onLaunchGame: (GameProfileData) -> Unit
) {
    private val container = RelicApplication.from(context).container
    private val d = context.resources.displayMetrics.density

    var selectedGenre: HomeGenreFilter = HomeGenreFilter.ALL
        private set

    private var statusTextView: TextView? = null
    private var updateBannerCard: GlassCardView? = null
    private var updateBannerText: TextView? = null
    private var updateDownloadUrl: String? = null
    private var detectedBannerCard: GlassCardView? = null
    private var detectedBannerText: TextView? = null
    private var detectedCandidatePkg: String? = null
    private var detectedCandidateName: String? = null
    private var sessionHealthText: TextView? = null
    private var updateCheckedOnce = false

    fun attachTopBars(homeRoot: ViewGroup) {
        val insertIndex = 1.coerceAtMost(homeRoot.childCount)

        val readinessCard = GlassCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (12 * d).toInt() }
        }
        val readinessBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (14 * d).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val topHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topHeaderRow.addView(TextView(context).apply {
            text = "Status Sistem"
            setTextAppearance(R.style.TextAppearance_Relic_Title)
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })

        val btnReconnect = chipAction("Reconnect Daemon") {
            container.wirelessAdbManager.restartDaemon()
            Toast.makeText(
                context,
                "Menghubungkan ulang daemon...",
                Toast.LENGTH_SHORT
            ).show()
            refreshReadinessStatus()
        }
        val btnPermFix = chipAction("Cek Izin") {
            if (!Settings.canDrawOverlays(context)) {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                    )
                }
            } else if (!container.permissionManager.isAccessibilityEnabled()) {
                runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            } else {
                Toast.makeText(context, "Semua izin utama aktif", Toast.LENGTH_SHORT).show()
            }
        }
        topHeaderRow.addView(btnReconnect)
        topHeaderRow.addView(btnPermFix.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = 0
        })

        val tvStatus = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Relic_Body)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, (6 * d).toInt(), 0, 0)
        }
        statusTextView = tvStatus

        readinessBox.addView(topHeaderRow)
        readinessBox.addView(tvStatus)
        readinessCard.addView(readinessBox)
        homeRoot.addView(readinessCard, insertIndex)

        val updCard = GlassCardView(context).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (8 * d).toInt() }
        }
        val updRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pad = (12 * d).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val updTv = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Relic_Body)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val updBtn = chipAction("Unduh") {
            updateDownloadUrl?.let { url ->
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }
        }
        updRow.addView(updTv)
        updRow.addView(updBtn)
        updCard.addView(updRow)
        updateBannerCard = updCard
        updateBannerText = updTv
        homeRoot.addView(updCard, insertIndex + 1)

        val detCard = GlassCardView(context).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (8 * d).toInt() }
        }
        val detRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pad = (12 * d).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val detTv = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Relic_Body)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val detBtn = chipAction("+ Tambah") {
            val pkg = detectedCandidatePkg ?: return@chipAction
            val name = detectedCandidateName ?: return@chipAction
            container.profileRepository.addGameIfMissing(pkg, name)
            detCard.visibility = View.GONE
            onProfilesRefresh()
        }
        detRow.addView(detTv)
        detRow.addView(detBtn)
        detCard.addView(detRow)
        detectedBannerCard = detCard
        detectedBannerText = detTv
        homeRoot.addView(detCard, insertIndex + 2)

        val groupedCard = GlassCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (10 * d).toInt() }
        }
        val groupedBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (12 * d).toInt()
            setPadding(pad, pad, pad, pad)
        }

        fun addGroupRow(groupTitle: String, chips: List<View>) {
            groupedBox.addView(TextView(context).apply {
                text = groupTitle
                setTextColor(ContextCompat.getColor(context, R.color.accent_orange_end))
                textSize = 11f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, (4 * d).toInt(), 0, (4 * d).toInt())
            })
            val hs = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (4 * d).toInt() }
            }
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            chips.forEach { row.addView(it) }
            hs.addView(row)
            groupedBox.addView(hs)
        }

        val gridChip = chipAction(if (container.profileRepository.overlayConfig.value.homeGridMode) "Tampilan: Grid" else "Tampilan: List") {}
        gridChip.setOnClickListener {
            container.profileRepository.updateOverlayConfig { it.copy(homeGridMode = !it.homeGridMode) }
            gridChip.text = if (container.profileRepository.overlayConfig.value.homeGridMode) "Tampilan: Grid" else "Tampilan: List"
            onProfilesRefresh()
        }
        val genreChips = listOf(gridChip) + HomeGenreFilter.entries.map { genre ->
            chipAction(genre.label) {
                selectedGenre = genre
                onProfilesRefresh()
            }
        }
        addGroupRow("Tampilan & Filter Genre", genreChips)

        addGroupRow(
            "Kontrol & Overlay",
            listOf(
                chipAction("Preview Floating NOXORA") {
                    if (!Settings.canDrawOverlays(context)) {
                        Toast.makeText(context, "Aktifkan izin Overlay terlebih dahulu", Toast.LENGTH_SHORT).show()
                    } else {
                        RelicForegroundService.startService(context, RelicForegroundService.ACTION_SHOW_OVERLAY_NOW)
                    }
                },
                chipAction("CPI & Speed") { showMouseCpiDialog() },
                chipAction("Uji Input Sandbox") { showInputSandboxDialog() },
                chipAction("Profil Universal") { activateUniversalProfile() }
            )
        )

        addGroupRow(
            "Preset & Backup",
            listOf(
                chipAction("Galeri Preset") { showPresetGalleryDialog() },
                chipAction("Impor .relic") { showImportRelicDialog() },
                chipAction("Backup & Restore") { showBackupRestoreDialog() }
            )
        )

        groupedCard.addView(groupedBox)
        homeRoot.addView(groupedCard, insertIndex + 3)

        val healthCard = GlassCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (12 * d).toInt() }
        }
        val healthTv = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Relic_Body)
            val pad = (12 * d).toInt()
            setPadding(pad, pad, pad, pad)
        }
        sessionHealthText = healthTv
        healthCard.addView(healthTv)
        homeRoot.addView(healthCard)

        refreshReadinessStatus()
        checkUpdatesAndNewGamesOnce()
    }

    fun refreshReadinessStatus() {
        val overlayOk = Settings.canDrawOverlays(context)
        val accOk = container.permissionManager.isAccessibilityEnabled()
        val daemonOk = container.nativeEngineBridge.isDaemonRingsAttached()
        val inputNames = readConnectedInputDevices()
        val (batPct, tempC) = readBatteryAndTemp()
        val cpi = container.profileRepository.overlayConfig.value.mouseCpiEstimate
        val spd = container.profileRepository.overlayConfig.value.cursorSpeed

        val permStr = if (overlayOk && accOk) "Izin Lengkap" else "Perlu Izin"
        val daemonStr = if (daemonOk) "Daemon Aktif" else "Daemon Standby"
        val devStr = if (inputNames.isEmpty()) "Belum ada Mouse/KB" else inputNames.joinToString(", ")

        statusTextView?.text =
            "$daemonStr • $permStr • $batPct% (${String.format("%.1f", tempC)}°C)\n" +
            "Perangkat: $devStr • CPI $cpi (${String.format("%.1fx", spd)})"

        val tel = container.nativeEngineBridge.telemetry.value
        sessionHealthText?.text =
            "Kesehatan Sesi: ${tel.eventsPerSec} ev/dtk • Latensi ${tel.inputLatencyUs / 1000f} ms • Ring ${if (tel.sharedRingsAttached) "SHM Aktif" else "Standby"}"
    }

    fun filterAndSortProfiles(list: List<GameProfileData>): List<GameProfileData> {
        val filtered = when (selectedGenre) {
            HomeGenreFilter.ALL -> list
            HomeGenreFilter.FPS_BR -> list.filter { inferGenre(it) == HomeGenreFilter.FPS_BR }
            HomeGenreFilter.MOBA -> list.filter { inferGenre(it) == HomeGenreFilter.MOBA }
            HomeGenreFilter.RPG -> list.filter { inferGenre(it) == HomeGenreFilter.RPG }
        }
        return filtered.sortedWith(
            compareByDescending<GameProfileData> { it.pinned }
                .thenByDescending { it.lastPlayedAtMs }
                .thenBy { it.displayName }
        )
    }

    fun formatCardSummary(profile: GameProfileData): String {
        val pinBadge = if (profile.pinned) "PIN • " else ""
        val vc = profile.viewConfig
        val lay = if (profile.displayPreset.presetId == DisplayPresetId.ORIGINAL.id) "Asli" else profile.displayPreset.presetId
        val last = if (profile.lastPlayedAtMs > 0L) {
            " • " + DateUtils.getRelativeTimeSpanString(profile.lastPlayedAtMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        } else ""
        return "${pinBadge}${profile.nodes.size} node • Sens ${String.format("%.1f", vc.sensitivityX)}/${String.format("%.1f", vc.sensitivityY)} • Layar $lay$last"
    }

    fun showCardContextMenu(anchor: View, profile: GameProfileData, allProfiles: List<GameProfileData>) {
        val popup = PopupMenu(context, anchor)
        val sameGameProfiles = allProfiles.filter { it.packageName == profile.packageName }
        popup.menu.add(0, 1, 0, if (profile.pinned) "Lepas Pin Favorit" else "Pin ke Atas")
        if (sameGameProfiles.size > 1) {
            popup.menu.add(0, 2, 1, "Ganti Profil (${sameGameProfiles.size})")
        }
        popup.menu.add(0, 3, 2, "Terapkan Preset & Preview Overlay")
        popup.menu.add(0, 4, 3, "Preset Layar (${profile.displayPreset.presetId})")
        popup.menu.add(0, 5, 4, if (profile.autoDndOnLaunch) "Auto-DND: ON" else "Auto-DND: OFF")
        popup.menu.add(0, 6, 5, "Tips Kontrol Genre")
        popup.menu.add(0, 7, 6, "Buat Shortcut Home Screen")
        popup.menu.add(0, 8, 7, "Duplikat Profil")
        popup.menu.add(0, 9, 8, "Hapus dari Home")

        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> {
                    container.profileRepository.saveProfile(profile.copy(pinned = !profile.pinned))
                    onProfilesRefresh()
                }
                2 -> showSwitchProfileForGameDialog(sameGameProfiles)
                3 -> {
                    showPresetGalleryDialog(targetPackage = profile.packageName)
                }
                4 -> showDisplayPresetForGameDialog(profile)
                5 -> toggleAutoDnd(profile)
                6 -> showGenreTipsDialog(profile)
                7 -> pinGameShortcut(profile)
                8 -> {
                    val dup = profile.copy(id = "dup-${UUID.randomUUID()}", displayName = "${profile.displayName} (Copy)")
                    container.profileRepository.saveProfile(dup)
                    onProfilesRefresh()
                }
                9 -> {
                    container.profileRepository.deleteProfile(profile.id)
                    onProfilesRefresh()
                }
            }
            true
        }
        popup.show()
    }

    fun markLaunchedAndApplyDnd(profile: GameProfileData) {
        container.profileRepository.saveProfile(profile.copy(lastPlayedAtMs = System.currentTimeMillis()))
        if (profile.autoDndOnLaunch) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.isNotificationPolicyAccessGranted) {
                runCatching { nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY) }
            }
        }
    }

    private fun showUpdateAvailablePopup(info: com.relicmp.noxora.core.update.ReleaseUpdateInfo) {
        val dlg = GlassDialog(context)
        val box = dialogContainer("Versi Baru Tersedia (${info.latestTag})")
        box.addView(TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Relic_Body)
            text = "Versi terpasang: v${BuildConfig.VERSION_NAME}\nVersi terbaru: ${info.latestTag}\n\nUnduh pembaruan APK sesuai perangkat Anda sekarang?"
        })
        box.addView(dialogButton("Unduh Sekarang") {
            dlg.dismiss()
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.apkDownloadUrl))) }
        })
        box.addView(dialogButton("Nanti") { dlg.dismiss() })
        dlg.setContentView(wrapCard(box))
        runCatching { dlg.show() }
    }

    private fun checkUpdatesAndNewGamesOnce() {
        if (updateCheckedOnce) return
        updateCheckedOnce = true
        scope.launch {
            GitHubReleaseUpdater.checkLatestRelease(BuildConfig.VERSION_NAME).onSuccess { info ->
                if (info.hasUpdate) {
                    updateDownloadUrl = info.apkDownloadUrl
                    updateBannerText?.text = "Update tersedia: ${info.latestTag} (terpasang v${BuildConfig.VERSION_NAME})"
                    updateBannerCard?.visibility = View.VISIBLE
                    showUpdateAvailablePopup(info)
                }
            }
            val detected = withContext(Dispatchers.IO) {
                container.freeFireDetector.scanAllLaunchableApps()
            }
            val existingPkgs = container.profileRepository.profiles.value.map { it.packageName }.toSet()
            val knownTargets = setOf("com.dts.freefireth", "com.dts.freefiremax", "com.tencent.ig", "com.mobile.legends", "com.activision.callofduty.shooter")
            val candidate = detected.firstOrNull { it.installed && it.packageName in knownTargets && it.packageName !in existingPkgs }
            if (candidate != null) {
                detectedCandidatePkg = candidate.packageName
                detectedCandidateName = candidate.displayName
                detectedBannerText?.text = "Game baru terdeteksi: ${candidate.displayName}"
                detectedBannerCard?.visibility = View.VISIBLE
            }
        }
    }

    private fun readConnectedInputDevices(): List<String> {
        val im = context.getSystemService(Context.INPUT_SERVICE) as? InputManager ?: return emptyList()
        val names = mutableListOf<String>()
        for (id in im.inputDeviceIds) {
            val dev = im.getInputDevice(id) ?: continue
            if (dev.isVirtual) continue
            val isMouse = (dev.sources and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
            val isKb = dev.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
            if (isMouse || isKb) {
                names.add(dev.name.take(22))
            }
        }
        return names.distinct().take(2)
    }

    private fun readBatteryAndTemp(): Pair<Int, Float> {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300
        return pct to (tenths / 10f)
    }

    private fun inferGenre(p: GameProfileData): HomeGenreFilter {
        if (p.genreTag == "MOBA" || p.packageName.contains("legends")) return HomeGenreFilter.MOBA
        if (p.genreTag == "RPG" || p.packageName.contains("genshin") || p.packageName.contains("roblox")) return HomeGenreFilter.RPG
        return HomeGenreFilter.FPS_BR
    }

    private fun showSwitchProfileForGameDialog(profiles: List<GameProfileData>) {
        val dlg = GlassDialog(context)
        val box = dialogContainer("Pilih Profil Game")
        for (p in profiles) {
            box.addView(dialogButton("${p.displayName} (${p.nodes.size} node)") {
                container.profileRepository.selectActiveProfile(p.id)
                dlg.dismiss()
                onLaunchGame(p)
            })
        }
        box.addView(dialogButton("Tutup") { dlg.dismiss() })
        dlg.setContentView(wrapCard(box))
        dlg.show()
    }

    private fun showPresetGalleryDialog(targetPackage: String? = null) {
        val dlg = GlassDialog(context)
        val box = dialogContainer("Galeri Preset & Preview Layout")
        for (tpl in PresetTemplateId.entries) {
            val preset = QuickStartPresetCatalog.buildPreset(tpl)
            val preview = object : View(context) {
                private val pDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF8A14.toInt() }
                private val pBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x22000000 }
                override fun onDraw(canvas: Canvas) {
                    canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 16f, 16f, pBg)
                    for (n in preset.nodes) {
                        canvas.drawCircle(n.xNorm * width, n.yNorm * height, 5f * d, pDot)
                    }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (54 * d).toInt()).apply {
                    bottomMargin = (6 * d).toInt()
                }
            }
            box.addView(preview)
            box.addView(dialogButton("Terapkan ${tpl.title} (${preset.nodes.size} node)") {
                val finalProfile = if (targetPackage != null) preset.copy(packageName = targetPackage) else preset
                container.profileRepository.saveProfile(finalProfile)
                container.profileRepository.selectActiveProfile(finalProfile.id)
                dlg.dismiss()
                onProfilesRefresh()
                Toast.makeText(context, "${tpl.title} diterapkan", Toast.LENGTH_SHORT).show()
            })
        }
        box.addView(dialogButton("Tutup") { dlg.dismiss() })
        dlg.setContentView(wrapCard(box))
        dlg.show()
    }

    private fun showImportRelicDialog() {
        val dlg = GlassDialog(context)
        val box = dialogContainer("Impor Kode Profil (.relic / JSON)")
        val et = EditText(context).apply {
            hint = "Tempel kode relic://profile/... atau JSON"
            maxLines = 4
        }
        box.addView(et)
        box.addView(dialogButton("Impor Sekarang") {
            val raw = et.text.toString()
            val decoded = ProfileQrCodec.decodeShareString(raw)
            val imported = decoded?.let { (container.profileSerializer.importFromJson(it) as? ProfileImportResult.Success)?.profile }
                ?: QuickStartPresetCatalog.convertExternalJson(raw)
            if (imported != null) {
                val copy = imported.copy(id = "imp-${UUID.randomUUID()}")
                container.profileRepository.saveProfile(copy)
                container.profileRepository.selectActiveProfile(copy.id)
                dlg.dismiss()
                onProfilesRefresh()
                Toast.makeText(context, "Diimpor: ${copy.displayName}", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Kode atau JSON tidak valid", Toast.LENGTH_SHORT).show()
            }
        })
        box.addView(dialogButton("Batal") { dlg.dismiss() })
        dlg.setContentView(wrapCard(box))
        dlg.show()
    }

    private fun showInputSandboxDialog() {
        val dlg = GlassDialog(context)
        val box = dialogContainer("Sandbox Uji Input Lokal")
        val tv = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Relic_Body)
            text = "Sentuh, klik mouse, atau tekan tombol keyboard di area ini untuk menguji respons input."
            val pad = (18 * d).toInt()
            setPadding(pad, pad, pad, pad)
            isFocusableInTouchMode = true
        }
        tv.setOnTouchListener { _, ev ->
            tv.text = "Touch: action=${ev.actionMasked} (${ev.x.toInt()}, ${ev.y.toInt()})"
            true
        }
        tv.setOnGenericMotionListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
                tv.text = "Mouse Hover: (${ev.x.toInt()}, ${ev.y.toInt()})"
                true
            } else false
        }
        tv.setOnKeyListener { _, keyCode, ev ->
            tv.text = "Key: ${KeyEvent.keyCodeToString(keyCode)} action=${ev.action}"
            true
        }
        box.addView(tv)
        box.addView(dialogButton("Tutup") { dlg.dismiss() })
        dlg.setContentView(wrapCard(box))
        dlg.show()
    }

    private fun showMouseCpiDialog() {
        val dlg = GlassDialog(context)
        val box = dialogContainer("CPI Mouse & Kecepatan Kursor")
        val cfg = container.profileRepository.overlayConfig.value
        var cpi = cfg.mouseCpiEstimate
        var speed = cfg.cursorSpeed
        val tv = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Relic_Body)
            text = "CPI: $cpi | Speed: ${String.format("%.1fx", speed)}"
        }
        val sbCpi = SeekBar(context).apply {
            max = 28
            progress = ((cpi - 400) / 100).coerceIn(0, 28)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    cpi = 400 + p * 100
                    tv.text = "CPI: $cpi | Speed: ${String.format("%.1fx", speed)}"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        val sbSpd = SeekBar(context).apply {
            max = 38
            progress = ((speed - 0.2f) * 10).toInt().coerceIn(0, 38)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    speed = 0.2f + p * 0.1f
                    tv.text = "CPI: $cpi | Speed: ${String.format("%.1fx", speed)}"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        box.addView(tv)
        box.addView(sbCpi)
        box.addView(sbSpd)
        box.addView(dialogButton("Simpan") {
            container.profileRepository.updateOverlayConfig { it.copy(mouseCpiEstimate = cpi, cursorSpeed = speed) }
            container.profileRepository.activeProfile.value?.let {
                container.nativeEngineBridge.applyProfile(it, speed)
            }
            refreshReadinessStatus()
            dlg.dismiss()
        })
        dlg.setContentView(wrapCard(box))
        dlg.show()
    }

    private fun showBackupRestoreDialog() {
        val dlg = GlassDialog(context)
        val box = dialogContainer("Backup & Restore Profil")
        val lastMs = container.profileRepository.overlayConfig.value.lastBackupAtMs
        val tv = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Relic_Body)
            text = if (lastMs > 0L) {
                "Backup terakhir: ${DateUtils.getRelativeTimeSpanString(lastMs)}"
            } else {
                "Belum ada riwayat backup."
            }
        }
        box.addView(tv)
        box.addView(dialogButton("Backup Semua Profil") {
            val file = QuickStartPresetCatalog.backupProfilesToDocuments(
                context,
                container.profileRepository.profiles.value,
                container.profileSerializer
            )
            if (file != null) {
                container.profileRepository.updateOverlayConfig { it.copy(lastBackupAtMs = System.currentTimeMillis()) }
                Toast.makeText(context, "Backup tersimpan: ${file.name}", Toast.LENGTH_SHORT).show()
            }
            dlg.dismiss()
        })
        box.addView(dialogButton("Pulihkan Backup Terakhir") {
            val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
            val file = File(baseDir, "RelicMousePro/backups/relic_profiles_backup.relic")
            if (!file.isFile) {
                Toast.makeText(context, "File backup tidak ditemukan", Toast.LENGTH_SHORT).show()
            } else {
                val raw = file.readText()
                val arr = runCatching { org.json.JSONArray(raw) }.getOrNull()
                var restored = 0
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val res = container.profileSerializer.importFromJson(arr.getString(i))
                        if (res is ProfileImportResult.Success) {
                            container.profileRepository.saveProfile(res.profile)
                            restored++
                        }
                    }
                }
                onProfilesRefresh()
                Toast.makeText(context, "$restored profil dipulihkan", Toast.LENGTH_SHORT).show()
            }
            dlg.dismiss()
        })
        dlg.setContentView(wrapCard(box))
        dlg.show()
    }

    private fun activateUniversalProfile() {
        val existing = container.profileRepository.profiles.value.firstOrNull { it.isGlobalFallback }
        if (existing != null) {
            container.profileRepository.selectActiveProfile(existing.id)
            Toast.makeText(context, "Profil Universal aktif: ${existing.displayName}", Toast.LENGTH_SHORT).show()
        } else {
            val created = QuickStartPresetCatalog.buildPreset(PresetTemplateId.FF_PC_CLASSIC).copy(
                id = "global-${UUID.randomUUID()}",
                displayName = "Universal Fallback Profile",
                isGlobalFallback = true
            )
            container.profileRepository.saveProfile(created)
            container.profileRepository.selectActiveProfile(created.id)
            onProfilesRefresh()
            Toast.makeText(context, "Profil Universal dibuat & diaktifkan", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showDisplayPresetForGameDialog(profile: GameProfileData) {
        val dlg = GlassDialog(context)
        val box = dialogContainer("Preset Layar: ${profile.displayName}")
        val choices = listOf(DisplayPresetId.ORIGINAL, DisplayPresetId.PCT_80, DisplayPresetId.PCT_70, DisplayPresetId.PCT_60)
        for (preset in choices) {
            box.addView(dialogButton("Resolusi ${preset.label}") {
                val updated = profile.copy(
                    displayPreset = profile.displayPreset.copy(
                        presetId = preset.id,
                        applyOnLaunch = preset != DisplayPresetId.ORIGINAL
                    )
                )
                container.profileRepository.saveProfile(updated)
                onProfilesRefresh()
                dlg.dismiss()
            })
        }
        dlg.setContentView(wrapCard(box))
        dlg.show()
    }

    private fun toggleAutoDnd(profile: GameProfileData) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!profile.autoDndOnLaunch && !nm.isNotificationPolicyAccessGranted) {
            Toast.makeText(context, "Izinkan akses Jangan Ganggu (DND) terlebih dahulu", Toast.LENGTH_LONG).show()
            runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
            return
        }
        container.profileRepository.saveProfile(profile.copy(autoDndOnLaunch = !profile.autoDndOnLaunch))
        onProfilesRefresh()
    }

    private fun showGenreTipsDialog(profile: GameProfileData) {
        val tips = when (inferGenre(profile)) {
            HomeGenreFilter.MOBA -> "Tips MOBA: Gunakan node Joystick (WASD) di analog kiri dan node Click untuk Basic Attack, Skill 1/2/3, Spell, dan Recall."
            HomeGenreFilter.RPG -> "Tips RPG: Aktifkan View Kamera Infinity + node Click untuk Skill/Interaksi, dan Edit G untuk beralih ke kursor."
            else -> "Tips FPS / BR: Pasang View Kamera di area kanan, aktifkan Aim PC + ADS Multiplier saat Scope, dan gunakan Edit G untuk loot."
        }
        val dlg = GlassDialog(context)
        val box = dialogContainer("Tips Kontrol: ${profile.displayName}")
        box.addView(TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Relic_Body)
            text = tips
        })
        box.addView(dialogButton("Tutup") { dlg.dismiss() })
        dlg.setContentView(wrapCard(box))
        dlg.show()
    }

    private fun pinGameShortcut(profile: GameProfileData) {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            Toast.makeText(context, "Launcher tidak mendukung pinned shortcut", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            putExtra("shortcut_package", profile.packageName)
        }
        val shortcut = ShortcutInfoCompat.Builder(context, "noxora_${profile.id}")
            .setShortLabel("Play ${profile.displayName}")
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(intent)
            .build()
        ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }

    private fun chipAction(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        setTextColor(ContextCompat.getColor(context, R.color.accent_orange_end))
        textSize = 12f
        setBackgroundResource(R.drawable.bg_chip_active)
        setPadding((10 * d).toInt(), (6 * d).toInt(), (10 * d).toInt(), (6 * d).toInt())
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = (6 * d).toInt() }
        setOnClickListener { onClick() }
    }

    private fun dialogContainer(title: String): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val pad = (18 * d).toInt()
        setPadding(pad, pad, pad, pad)
        addView(TextView(context).apply {
            text = title
            setTextAppearance(R.style.TextAppearance_Relic_Title)
            setPadding(0, 0, 0, (10 * d).toInt())
        })
    }

    private fun dialogButton(label: String, onClick: () -> Unit): Button = Button(context).apply {
        text = label
        isAllCaps = false
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (6 * d).toInt() }
        setOnClickListener { onClick() }
    }

    private fun wrapCard(content: View): View = GlassCardView(context).apply {
        addView(content)
    }
}
