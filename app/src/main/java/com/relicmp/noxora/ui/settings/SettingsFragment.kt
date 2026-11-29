package com.relicmp.noxora.ui.settings

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.relicmp.noxora.R
import com.relicmp.noxora.RelicApplication
import com.relicmp.noxora.core.daemon.ConnectionPhase
import com.relicmp.noxora.core.daemon.TestInjectResult
import com.relicmp.noxora.core.service.RelicForegroundService
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.LogCategory
import com.relicmp.noxora.data.model.ViewConfigData
import com.relicmp.noxora.data.serializer.ProfileImportResult
import com.relicmp.noxora.databinding.FragmentSettingsBinding
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = requireNotNull(_binding)
    private var selectedLogCategory: LogCategory? = null
    private var logSearchQuery: String = ""
    private var displayControlsBinder: com.relicmp.noxora.core.display.DisplayControlsBinder? = null

    private val notifPairPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val ctx = context ?: return@registerForActivityResult
        if (granted) {
            launchAdbPairingNotificationFlow(ctx)
        } else {
            Toast.makeText(ctx, "Izin notifikasi diperlukan untuk pairing ADB via notifikasi.", Toast.LENGTH_LONG).show()
        }
    }

    private val importJsonLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val ctx = requireContext()
        val raw = runCatching {
            ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull() ?: return@registerForActivityResult
        val result = RelicApplication.from(ctx).container.profileRepository.importProfileJson(raw)
        binding.tvProfileIoStatus.text = when (result) {
            is ProfileImportResult.Success -> {
                val migrated = result.migratedFromVersion?.let { " • Migrasi v$it->v${GameProfileData.CURRENT_SCHEMA_VERSION}" }.orEmpty()
                "Import sukses: ${result.profile.displayName} (${result.profile.nodes.size} node)$migrated"
            }
            is ProfileImportResult.Error -> "Import ditolak: ${result.reason}"
        }
    }

    private val exportJsonLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val ctx = requireContext()
        val json = RelicApplication.from(ctx).container.profileRepository.exportActiveProfileJson()
        if (json == null) {
            binding.tvProfileIoStatus.text = "Belum ada profil aktif. Tambahkan game di Home terlebih dahulu."
            return@registerForActivityResult
        }
        runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        }.onSuccess {
            binding.tvProfileIoStatus.text = "Export JSON v${GameProfileData.CURRENT_SCHEMA_VERSION} + SHA-256 berhasil disimpan."
        }.onFailure {
            binding.tvProfileIoStatus.text = "Gagal menulis file: ${it.message}"
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupSectionTabs()
        setupHostingSection()
        setupProfilesAndViewSection()
        setupLogsSection()
        setupBatterySection()
        val container = com.relicmp.noxora.RelicApplication.from(requireContext()).container
        AdvancedFeaturesSettingsBinder.attachToProfilesSection(
            context = requireContext(),
            containerView = binding.sectionProfiles,
            profileRepository = container.profileRepository,
            serializer = container.profileSerializer,
            scope = viewLifecycleOwner.lifecycleScope,
            onProfileChanged = {
                container.profileRepository.activeProfile.value?.let {
                    container.nativeEngineBridge.applyProfile(it, container.profileRepository.overlayConfig.value.cursorSpeed)
                }
            }
        )
        AdvancedFeaturesSettingsBinder.attachToBatterySection(
            context = requireContext(),
            containerView = binding.sectionBattery,
            profileRepository = container.profileRepository
        )
        observeReactiveState()
        selectSection(0)
    }

    override fun onDestroyView() {
        displayControlsBinder = null
        _binding = null
        super.onDestroyView()
    }

    private fun setupSectionTabs() {
        binding.tabHosting.setOnClickListener { selectSection(0) }
        binding.tabProfiles.setOnClickListener { selectSection(1) }
        binding.tabLogs.setOnClickListener { selectSection(2) }
        binding.tabBattery.setOnClickListener { selectSection(3) }
    }

    private fun selectSection(index: Int) {
        val sections = listOf(
            binding.sectionHosting,
            binding.sectionProfiles,
            binding.sectionLogs,
            binding.sectionBattery
        )
        val tabs = listOf(
            binding.tabHosting,
            binding.tabProfiles,
            binding.tabLogs,
            binding.tabBattery
        )
        sections.forEachIndexed { i, v -> v.visibility = if (i == index) View.VISIBLE else View.GONE }
        tabs.forEachIndexed { i, btn ->
            val active = (i == index)
            btn.background = ContextCompat.getDrawable(
                requireContext(),
                if (active) R.drawable.bg_orange_pill_button else R.drawable.bg_glass_pill_button
            )
            btn.setTextColor(
                ContextCompat.getColor(
                    requireContext(),
                    if (active) R.color.text_on_accent else R.color.text_primary
                )
            )
        }
    }

    private fun setupHostingSection() {
        val ctx = requireContext()
        val container = RelicApplication.from(ctx).container
        binding.tvDaemonShellCmd.text = container.connectionManager.buildAbiDeployCommand()

        binding.btnNotifPairAdb.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !container.permissionManager.hasPostNotificationsPermission()
            ) {
                notifPairPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                launchAdbPairingNotificationFlow(ctx)
            }
        }
        binding.btnOpenWirelessDebug.setOnClickListener {
            if (container.permissionManager.hasPostNotificationsPermission() &&
                !container.hostingRepository.status.value.pairingNotificationActive
            ) {
                container.hostingRepository.startPairingViaNotification()
            }
            runCatching { startActivity(container.permissionManager.buildWirelessDebuggingIntent()) }
        }
        binding.btnMdnsScan.setOnClickListener {
            container.wirelessAdbManager.startMdnsDiscovery()
        }
        binding.btnPairAdb.setOnClickListener {
            val code = binding.etPairCode.text.toString().trim()
            val port = binding.etPairPort.text.toString().trim().toIntOrNull() ?: 0
            val host = container.wirelessAdbManager.endpoints.value.pairingHost
            container.wirelessAdbManager.pairDevice(host, port, code)
        }
        binding.btnDaemonStart.setOnClickListener {
            val port = binding.etConnectPort.text.toString().trim().toIntOrNull()
                ?: container.wirelessAdbManager.endpoints.value.connectPort
            val host = container.wirelessAdbManager.endpoints.value.connectHost
            container.wirelessAdbManager.startDaemon(host, port)
        }
        binding.btnDaemonRestart.setOnClickListener {
            container.wirelessAdbManager.restartDaemon()
        }
        binding.btnDaemonStop.setOnClickListener {
            container.wirelessAdbManager.stopDaemon()
            container.hostingRepository.stopPairingNotification()
        }
        binding.btnTestInject.setOnClickListener {
            val dm = resources.displayMetrics
            viewLifecycleOwner.lifecycleScope.launch {
                val res = container.connectionManager.runTestInjection(dm.widthPixels, dm.heightPixels)
                val msg = when (res) {
                    is TestInjectResult.Success -> {
                        val via = if (res.viaSharedRing) "SHM Ring" else "IPC Socket"
                        "Sukses: tap (${res.xAbs}, ${res.yAbs}) dikirim lewat $via -> uinput."
                    }
                    is TestInjectResult.Rejected -> "Ditolak: ${res.reason}"
                }
                binding.tvTestInjectResult.text = msg
            }
        }
        binding.switchAutoReconnect.setOnCheckedChangeListener { _, checked ->
            container.profileRepository.updateOverlayConfig { it.copy(autoReconnectDaemon = checked) }
        }
    }

    private fun launchAdbPairingNotificationFlow(ctx: Context) {
        val container = RelicApplication.from(ctx).container
        container.hostingRepository.startPairingViaNotification()
        Toast.makeText(
            ctx,
            "Notifikasi Pairing ADB aktif! Buka Wireless Debugging lalu balas kode 6 digit langsung di notifikasi.",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun setupProfilesAndViewSection() {
        val ctx = requireContext()
        val container = RelicApplication.from(ctx).container

        binding.btnProfileCreate.setOnClickListener {
            val rawName = binding.etProfileNameInput.text.toString().trim()
            val targetPkg = container.profileRepository.activeProfile.value?.packageName ?: GameProfileData.PKG_FREE_FIRE
            val name = rawName.ifBlank { "Profil ${container.profileRepository.profiles.value.size + 1}" }
            val created = container.profileRepository.createProfile(name, targetPkg)
            binding.etProfileNameInput.setText("")
            binding.tvProfileIoStatus.text = "Profil dibuat: ${created.displayName}"
        }
        binding.btnProfileRename.setOnClickListener {
            val active = container.profileRepository.activeProfile.value
            val newName = binding.etProfileNameInput.text.toString().trim()
            if (active == null) {
                binding.tvProfileIoStatus.text = "Pilih profil aktif terlebih dahulu."
                return@setOnClickListener
            }
            if (newName.isBlank()) {
                binding.tvProfileIoStatus.text = "Masukkan nama baru pada kolom nama profil."
                return@setOnClickListener
            }
            if (container.profileRepository.renameProfile(active.id, newName)) {
                binding.etProfileNameInput.setText("")
                binding.tvProfileIoStatus.text = "Nama profil diubah menjadi: $newName"
            }
        }
        binding.btnProfileDelete.setOnClickListener {
            val active = container.profileRepository.activeProfile.value
            if (active == null) {
                binding.tvProfileIoStatus.text = "Tidak ada profil aktif untuk dihapus."
                return@setOnClickListener
            }
            val removedName = active.displayName
            if (container.profileRepository.deleteProfile(active.id)) {
                binding.tvProfileIoStatus.text = "Profil dihapus: $removedName"
            }
        }
        binding.btnImportProfile.setOnClickListener {
            importJsonLauncher.launch(arrayOf("application/json", "text/plain"))
        }
        binding.btnExportProfile.setOnClickListener {
            val name = container.profileRepository.activeProfile.value?.displayName ?: "relic_profile"
            exportJsonLauncher.launch("${name.lowercase().replace(" ", "_")}_v${GameProfileData.CURRENT_SCHEMA_VERSION}.json")
        }
        binding.btnPreviewOverlay.setOnClickListener {
            if (!android.provider.Settings.canDrawOverlays(ctx)) {
                Toast.makeText(ctx, "Aktifkan izin Overlay di tab Izin terlebih dahulu.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            RelicForegroundService.startService(ctx, RelicForegroundService.ACTION_SHOW_OVERLAY_NOW)
        }

        binding.seekSensX.setOnSeekBarChangeListener(seekListener { p ->
            val v = p / 10f
            updateViewConfig { it.copy(sensitivityX = v) }
        })
        binding.seekSensY.setOnSeekBarChangeListener(seekListener { p ->
            val v = p / 10f
            updateViewConfig { it.copy(sensitivityY = v) }
        })
        binding.seekAccel.setOnSeekBarChangeListener(seekListener { p ->
            val v = p / 100f
            updateViewConfig { it.copy(acceleration = v) }
        })
        binding.seekEditGOffset.setOnSeekBarChangeListener(seekListener { p ->
            val v = p / 100f
            updateViewConfig { it.copy(editGHiddenOffset = v) }
        })
        binding.seekJitterCutoff.setOnSeekBarChangeListener(seekListener { p ->
            val v = 0.2f + p * 0.1f
            updateViewConfig { it.copy(antiJitterMinCutoff = v) }
        })
        binding.seekJitterBeta.setOnSeekBarChangeListener(seekListener { p ->
            val v = p / 1000f
            updateViewConfig { it.copy(antiJitterBeta = v) }
        })
        binding.seekAimAssist.setOnSeekBarChangeListener(seekListener { p ->
            val v = p / 100f
            updateViewConfig { it.copy(aimAssistStrength = v) }
        })
        binding.switchAimPc.setOnCheckedChangeListener { _, checked ->
            updateViewConfig { it.copy(aimPcEnabled = checked) }
        }
        binding.switchAntiStutter.setOnCheckedChangeListener { _, checked ->
            updateViewConfig { it.copy(antiStutterEnabled = checked) }
        }

        val dispBinder = com.relicmp.noxora.core.display.DisplayControlsBinder(
            context = ctx,
            root = binding.cardSettingsDisplay,
            displayManager = container.displayOverrideManager,
            scope = viewLifecycleOwner.lifecycleScope,
            isGameInForeground = {
                container.foregroundSessionCoordinator.state.value is
                    com.relicmp.noxora.domain.session.ForegroundSessionState.Active
            },
            currentProfilePresetProvider = {
                container.profileRepository.activeProfile.value?.displayPreset
                    ?: com.relicmp.noxora.domain.display.DisplayProfilePresetData()
            },
            onProfilePresetChanged = { updatedPreset ->
                val current = container.profileRepository.activeProfile.value
                if (current != null) {
                    container.profileRepository.saveProfile(current.copy(displayPreset = updatedPreset))
                }
            }
        )
        dispBinder.initialize()
        displayControlsBinder = dispBinder
    }

    private fun updateViewConfig(transform: (ViewConfigData) -> ViewConfigData) {
        val container = RelicApplication.from(requireContext()).container
        val current = container.profileRepository.activeProfile.value ?: container.profileRepository.addGameIfMissing(
            GameProfileData.PKG_FREE_FIRE,
            "Free Fire"
        )
        val updated = current.copy(viewConfig = transform(current.viewConfig))
        container.profileRepository.saveProfile(updated)
        container.nativeEngineBridge.applyProfile(updated, container.profileRepository.overlayConfig.value.cursorSpeed)
    }

    private fun bindViewConfig(vc: ViewConfigData) {
        binding.tvSensX.text = "${getString(R.string.profile_sens_x)}: ${String.format("%.1f", vc.sensitivityX)}"
        binding.seekSensX.progress = (vc.sensitivityX * 10f).toInt().coerceIn(0, 100)
        binding.tvSensY.text = "${getString(R.string.profile_sens_y)}: ${String.format("%.1f", vc.sensitivityY)}"
        binding.seekSensY.progress = (vc.sensitivityY * 10f).toInt().coerceIn(0, 100)
        binding.tvAccel.text = "${getString(R.string.profile_accel)}: ${String.format("%.2f", vc.acceleration)}"
        binding.seekAccel.progress = (vc.acceleration * 100f).toInt().coerceIn(0, 200)
        binding.tvEditGOffset.text = "${getString(R.string.profile_edit_g_offset)}: ${(vc.editGHiddenOffset * 100).toInt()}%"
        binding.seekEditGOffset.progress = (vc.editGHiddenOffset * 100f).toInt().coerceIn(0, 100)
        binding.tvJitterCutoff.text = "${getString(R.string.profile_antijitter_cutoff)}: ${String.format("%.1f Hz", vc.antiJitterMinCutoff)}"
        binding.seekJitterCutoff.progress = ((vc.antiJitterMinCutoff - 0.2f) * 10f).toInt().coerceIn(0, 50)
        binding.tvJitterBeta.text = "${getString(R.string.profile_antijitter_beta)}: ${String.format("%.3f", vc.antiJitterBeta)}"
        binding.seekJitterBeta.progress = (vc.antiJitterBeta * 1000f).toInt().coerceIn(0, 100)
        binding.tvAimAssist.text = "${getString(R.string.profile_aim_assist)}: ${(vc.aimAssistStrength * 100).toInt()}%"
        binding.seekAimAssist.progress = (vc.aimAssistStrength * 100f).toInt().coerceIn(0, 100)
        if (binding.switchAimPc.isChecked != vc.aimPcEnabled) {
            binding.switchAimPc.isChecked = vc.aimPcEnabled
        }
        if (binding.switchAntiStutter.isChecked != vc.antiStutterEnabled) {
            binding.switchAntiStutter.isChecked = vc.antiStutterEnabled
        }
    }

    private fun setupLogsSection() {
        val ctx = requireContext()
        val container = RelicApplication.from(ctx).container
        val logs = container.logRepository

        val categories = listOf(
            null to R.string.logs_cat_all,
            LogCategory.CRASH to R.string.logs_cat_crash,
            LogCategory.VIEW to R.string.logs_cat_view,
            LogCategory.SETTING to R.string.logs_cat_setting,
            LogCategory.MAPPING to R.string.logs_cat_mapping,
            LogCategory.INPUT to R.string.logs_cat_input,
            LogCategory.DAEMON to R.string.logs_cat_daemon,
            LogCategory.CONNECTION to R.string.logs_cat_connection
        )
        renderLogFilterChips(categories)

        binding.etLogSearch.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                logSearchQuery = s?.toString().orEmpty()
                refreshLogText()
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        binding.tvLastCrashBanner.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                container.crashSupervisor.clearLastCrashMarker()
            }
        }
        binding.btnLogsCopy.setOnClickListener {
            val text = logs.formatAll(selectedLogCategory, logSearchQuery).ifBlank { "Tidak ada log." }
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("RelicMouseProLogs", text))
            Toast.makeText(ctx, "Log disalin ke clipboard.", Toast.LENGTH_SHORT).show()
        }
        binding.btnLogsClear.setOnClickListener {
            logs.clear(selectedLogCategory)
            refreshLogText()
        }
        binding.btnLogsShare.setOnClickListener {
            val file = logs.writeShareableLogFile(selectedLogCategory)
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(share, getString(R.string.logs_btn_share)))
        }
    }

    private fun renderLogFilterChips(categories: List<Pair<LogCategory?, Int>>) {
        val ctx = requireContext()
        binding.rowLogFilters.removeAllViews()
        for ((cat, labelRes) in categories) {
            val active = (cat == selectedLogCategory)
            val btn = Button(ctx, null, 0, R.style.Widget_Relic_GlassPillButton).apply {
                text = getString(labelRes)
                minHeight = (38 * resources.displayMetrics.density).toInt()
                background = ContextCompat.getDrawable(
                    ctx,
                    if (active) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive
                )
                setTextColor(
                    ContextCompat.getColor(
                        ctx,
                        if (active) R.color.accent_orange_end else R.color.text_secondary
                    )
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = 8 }
                setOnClickListener {
                    selectedLogCategory = cat
                    renderLogFilterChips(categories)
                    refreshLogText()
                }
            }
            binding.rowLogFilters.addView(btn)
        }
    }

    private fun refreshLogText() {
        val logs = RelicApplication.from(requireContext()).container.logRepository
        val content = logs.formatAll(selectedLogCategory, logSearchQuery)
        val kb = logs.rotatingLogBytes() / 1024L
        binding.tvLogStorageInfo.text = "File log rotasi aktif: $kb KB / 256 KB maks per segmen"
        binding.tvLogOutput.text = content.ifBlank { "Belum ada catatan log yang cocok." }
    }

    private fun setupBatterySection() {
        val ctx = requireContext()
        val container = RelicApplication.from(ctx).container
        binding.switchBatterySaver.setOnCheckedChangeListener { _, checked ->
            container.profileRepository.updateOverlayConfig { it.copy(batterySaverEnabled = checked) }
        }
        binding.switchWakelock.setOnCheckedChangeListener { _, checked ->
            container.profileRepository.updateOverlayConfig { it.copy(wakeLockEnabled = checked) }
        }
        binding.btnExitAllServices.setOnClickListener {
            container.displayOverrideManager.restoreOriginalAsync("Exit semua service")
            RelicForegroundService.exitAll(ctx)
            container.wirelessAdbManager.stopDaemon()
            container.hostingRepository.stopPairingNotification()
            Toast.makeText(ctx, "Semua service & daemon dihentikan bersih.", Toast.LENGTH_SHORT).show()
        }
        binding.btnBatteryRestoreDisplay.setOnClickListener {
            container.displayOverrideManager.restoreOriginalAsync("Tombol Settings Kembalikan Asli")
            Toast.makeText(ctx, "Perintah kembalikan layar asli dijalankan.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun observeReactiveState() {
        val container = RelicApplication.from(requireContext()).container
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    container.hostingRepository.status.collectLatest { hostStatus ->
                        val notifTag = if (hostStatus.pairingNotificationActive) "[Notif Aktif]" else "[Notif Nonaktif]"
                        val portHint = if (hostStatus.pairingPort > 0) " • Pair:${hostStatus.pairingPort}" else ""
                        binding.tvNotifPairingStatus.text = "$notifTag$portHint — ${hostStatus.lastNotificationMessage}"
                        binding.tvDaemonStatus.text = hostStatus.phaseMessage

                        val phaseRes = when (hostStatus.connectionPhase) {
                            ConnectionPhase.DISCONNECTED -> R.string.hosting_phase_disconnected
                            ConnectionPhase.PAIRING -> R.string.hosting_phase_pairing
                            ConnectionPhase.CONNECTING -> R.string.hosting_phase_connecting
                            ConnectionPhase.ACTIVE -> R.string.hosting_phase_active
                            ConnectionPhase.ERROR -> R.string.hosting_phase_error
                        }
                        val phaseActive = hostStatus.connectionPhase == ConnectionPhase.ACTIVE
                        binding.tvHostingPhaseChip.text = getString(phaseRes)
                        binding.tvHostingPhaseChip.background = ContextCompat.getDrawable(
                            requireContext(),
                            if (phaseActive) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive
                        )
                        binding.tvHostingPhaseChip.setTextColor(
                            ContextCompat.getColor(
                                requireContext(),
                                if (phaseActive) R.color.accent_orange_end else R.color.text_secondary
                            )
                        )

                        val diag = hostStatus.diagnostics
                        binding.tvDiagDevices.text = "${diag.detectedDevices} (${diag.grabbedDevices} grab)"
                        binding.tvDiagEps.text = "${diag.eventsPerSec} ev/s"
                        binding.tvDiagRingLatency.text = "${diag.ringLatencyUs} us"
                        binding.chipDiagGrabStatus.text = getString(
                            if (diag.grabActive) R.string.diag_grab_on else R.string.diag_grab_off
                        )
                        binding.chipDiagGrabStatus.background = ContextCompat.getDrawable(
                            requireContext(),
                            if (diag.grabActive) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive
                        )
                        binding.chipDiagGrabStatus.setTextColor(
                            ContextCompat.getColor(
                                requireContext(),
                                if (diag.grabActive) R.color.accent_orange_end else R.color.text_secondary
                            )
                        )
                        if (diag.lastTestInjectSummary.isNotBlank()) {
                            binding.tvTestInjectResult.text = diag.lastTestInjectSummary
                        }
                    }
                }
                launch {
                    container.wirelessAdbManager.endpoints.collectLatest { ep ->
                        if (ep.pairingPort > 0 && binding.etPairPort.text.isNullOrBlank()) {
                            binding.etPairPort.setText(ep.pairingPort.toString())
                        }
                        if (ep.connectPort > 0 && binding.etConnectPort.text.isNullOrBlank()) {
                            binding.etConnectPort.setText(ep.connectPort.toString())
                        }
                    }
                }
                launch {
                    container.nativeEngineBridge.telemetry.collectLatest { tel ->
                        binding.tvDaemonTelemetry.text =
                            "Native=${tel.nativeLoaded} • SHM=${tel.sharedRingsAttached} • Mode=${tel.mode} • Latensi=${tel.inputLatencyUs} us • Frame=${tel.frameTimeUs} us"
                    }
                }
                launch {
                    container.profileRepository.profiles.collectLatest { list ->
                        renderProfilesList(list, container.profileRepository.activeProfile.value?.id)
                    }
                }
                launch {
                    container.profileRepository.activeProfile.collectLatest { profile ->
                        renderProfilesList(container.profileRepository.profiles.value, profile?.id)
                        if (profile != null) {
                            bindViewConfig(profile.viewConfig)
                            displayControlsBinder?.syncFromProfilePreset(profile.displayPreset)
                        }
                    }
                }
                launch {
                    container.displayOverrideManager.uiState.collectLatest { st ->
                        displayControlsBinder?.render(st)
                    }
                }
                launch {
                    container.profileRepository.overlayConfig.collectLatest { cfg ->
                        if (binding.switchAutoReconnect.isChecked != cfg.autoReconnectDaemon) {
                            binding.switchAutoReconnect.isChecked = cfg.autoReconnectDaemon
                        }
                        if (binding.switchBatterySaver.isChecked != cfg.batterySaverEnabled) {
                            binding.switchBatterySaver.isChecked = cfg.batterySaverEnabled
                        }
                        if (binding.switchWakelock.isChecked != cfg.wakeLockEnabled) {
                            binding.switchWakelock.isChecked = cfg.wakeLockEnabled
                        }
                    }
                }
                launch {
                    container.logRepository.entries.collectLatest {
                        refreshLogText()
                    }
                }
                launch {
                    container.crashSupervisor.lastCrashFlow.collectLatest { marker ->
                        if (marker.crashedAtMs > 0L && marker.summary.isNotBlank()) {
                            val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US)
                            binding.tvLastCrashBanner.visibility = View.VISIBLE
                            binding.tvLastCrashBanner.text =
                                "Sesi sebelumnya crash (${fmt.format(Date(marker.crashedAtMs))}): ${marker.summary} • Ketuk untuk tutup"
                        } else {
                            binding.tvLastCrashBanner.visibility = View.GONE
                        }
                    }
                }
            }
        }
    }

    private fun renderProfilesList(profiles: List<GameProfileData>, activeId: String?) {
        val ctx = context ?: return
        val container = RelicApplication.from(ctx).container
        binding.tvProfileMgrTitle.text = getString(R.string.profile_mgr_title, profiles.size)
        binding.containerProfilesList.removeAllViews()
        if (profiles.isEmpty()) {
            return
        }
        for (profile in profiles) {
            val active = (profile.id == activeId)
            val btn = Button(ctx, null, 0, R.style.Widget_Relic_GlassPillButton).apply {
                text = "${profile.displayName} • ${profile.nodes.size} node (${profile.packageName})"
                background = ContextCompat.getDrawable(
                    ctx,
                    if (active) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive
                )
                setTextColor(
                    ContextCompat.getColor(
                        ctx,
                        if (active) R.color.accent_orange_end else R.color.text_primary
                    )
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 6 }
                setOnClickListener {
                    container.profileRepository.selectActiveProfile(profile.id)
                    container.nativeEngineBridge.applyProfile(profile, container.profileRepository.overlayConfig.value.cursorSpeed)
                    binding.tvProfileIoStatus.text = "Profil aktif: ${profile.displayName}"
                }
            }
            binding.containerProfilesList.addView(btn)
        }
    }

    private fun seekListener(onChange: (Int) -> Unit): SeekBar.OnSeekBarChangeListener {
        return object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) onChange(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        }
    }
}
