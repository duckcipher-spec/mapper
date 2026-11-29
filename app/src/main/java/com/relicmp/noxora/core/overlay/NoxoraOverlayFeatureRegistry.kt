package com.relicmp.noxora.core.overlay

import com.relicmp.noxora.R
import com.relicmp.noxora.core.nativeengine.NativeEngineBridge
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.MappingNodeType
import com.relicmp.noxora.data.model.OverlayCursorConfig
import com.relicmp.noxora.data.repository.ProfileRepository

enum class NoxoraFeatureCategory(val title: String) {
    AIM_CAMERA("Aim & Camera"),
    MAPPING_MACRO("Mapping & Macro"),
    VISUAL_HUD("Visual & HUD"),
    DISPLAY_SYSTEM("Display & System"),
    PROFILES_TOOLS("Profiles & Tools")
}

data class NoxoraFeatureStateContext(
    val profile: GameProfileData?,
    val overlayConfig: OverlayCursorConfig,
    val nativeBridge: NativeEngineBridge
)

data class NoxoraFeatureDef(
    val id: String,
    val title: String,
    val description: String,
    val category: NoxoraFeatureCategory,
    val iconRes: Int,
    val supportsToggle: Boolean,
    val statusText: (NoxoraFeatureStateContext) -> String,
    val isActive: (NoxoraFeatureStateContext) -> Boolean,
    val onToggle: ((ProfileRepository, GameProfileData?, Boolean) -> Unit)? = null
)

object NoxoraOverlayFeatureRegistry {

    val allFeatures: List<NoxoraFeatureDef> = listOf(
        NoxoraFeatureDef(
            id = "mapping_canvas",
            title = "Mapping Canvas & Node Editor",
            description = "Tambah, geser, hapus, dan atur node Click, Joystick, View, Macro, Typing, Swipe, dan Radial Menu.",
            category = NoxoraFeatureCategory.MAPPING_MACRO,
            iconRes = R.drawable.ic_node_click,
            supportsToggle = false,
            statusText = { ctx -> "${ctx.profile?.nodes?.size ?: 0} node aktif" },
            isActive = { ctx -> (ctx.profile?.nodes?.isNotEmpty()) == true }
        ),
        NoxoraFeatureDef(
            id = "key_capture",
            title = "Key Capture & Remapping",
            description = "Tangkap tombol keyboard atau mouse (termasuk M4/M5 dan Scroll) secara langsung dari daemon.",
            category = NoxoraFeatureCategory.MAPPING_MACRO,
            iconRes = R.drawable.ic_node_typing,
            supportsToggle = false,
            statusText = { ctx -> if (ctx.nativeBridge.isDaemonRingsAttached()) "Daemon siap" else "Fallback Android" },
            isActive = { ctx -> ctx.nativeBridge.isDaemonRingsAttached() }
        ),
        NoxoraFeatureDef(
            id = "infinity_camera",
            title = "Infinity Camera (View Engine)",
            description = "Kontrol kamera 360 derajat dengan kurva sensitivitas X/Y dan akselerasi terukur.",
            category = NoxoraFeatureCategory.AIM_CAMERA,
            iconRes = R.drawable.ic_node_view,
            supportsToggle = true,
            statusText = { ctx ->
                val vc = ctx.profile?.viewConfig
                if (vc != null) "Sens ${String.format("%.1f", vc.sensitivityX)} / ${String.format("%.1f", vc.sensitivityY)}" else "Nonaktif"
            },
            isActive = { ctx -> ctx.profile?.nodes?.any { it.type == MappingNodeType.VIEW } == true },
            onToggle = { repo, prof, enabled ->
                if (prof != null) {
                    repo.saveProfile(prof.copy(viewConfig = prof.viewConfig.copy(antiStutterEnabled = enabled)))
                }
            }
        ),
        NoxoraFeatureDef(
            id = "one_euro_filter",
            title = "One Euro Anti-Jitter Filter",
            description = "Filter adaptif untuk meredam getaran sensor mouse mikro tanpa menambah lag saat flick.",
            category = NoxoraFeatureCategory.AIM_CAMERA,
            iconRes = R.drawable.ic_node_view,
            supportsToggle = false,
            statusText = { ctx ->
                val vc = ctx.profile?.viewConfig
                if (vc != null) "Cutoff ${String.format("%.1f", vc.antiJitterMinCutoff)}" else "Default"
            },
            isActive = { ctx -> (ctx.profile?.viewConfig?.antiJitterMinCutoff ?: 0f) > 0f }
        ),
        NoxoraFeatureDef(
            id = "aim_assist_pc",
            title = "Aim Assist & Aim PC",
            description = "Smoothing mikro berbasis kecepatan rendah dan mode Aim PC otomatis saat kursor disembunyikan.",
            category = NoxoraFeatureCategory.AIM_CAMERA,
            iconRes = R.drawable.ic_node_view,
            supportsToggle = true,
            statusText = { ctx -> if (ctx.profile?.viewConfig?.aimPcEnabled == true) "Aktif" else "Nonaktif" },
            isActive = { ctx -> ctx.profile?.viewConfig?.aimPcEnabled == true },
            onToggle = { repo, prof, enabled ->
                if (prof != null) {
                    repo.saveProfile(prof.copy(viewConfig = prof.viewConfig.copy(aimPcEnabled = enabled)))
                }
            }
        ),
        NoxoraFeatureDef(
            id = "edit_g_mode",
            title = "Edit G Mode & Cursor Offset",
            description = "Tombol cepat untuk beralih antara mode kamera Aim dan mode kursor UI beserta offset horizontal.",
            category = NoxoraFeatureCategory.AIM_CAMERA,
            iconRes = R.drawable.ic_node_view,
            supportsToggle = false,
            statusText = { ctx ->
                val vc = ctx.profile?.viewConfig
                if (vc != null) "Offset ${String.format("%.2f", vc.editGHiddenOffset)}" else "Default"
            },
            isActive = { ctx -> (ctx.profile?.viewConfig?.editGKeyCode ?: 0) != 0 }
        ),
        NoxoraFeatureDef(
            id = "joystick_exclusion",
            title = "Joystick Exclusion Zone",
            description = "Melindungi area analog kiri dari re-anchor kamera infinity agar pergerakan WASD tidak terganggu.",
            category = NoxoraFeatureCategory.AIM_CAMERA,
            iconRes = R.drawable.ic_node_joystick,
            supportsToggle = false,
            statusText = { ctx -> "${((ctx.profile?.viewConfig?.joystickExclusionX ?: 0.36f) * 100).toInt()}% lebar" },
            isActive = { true }
        ),
        NoxoraFeatureDef(
            id = "ads_scope_multiplier",
            title = "Dynamic ADS Scope Multiplier",
            description = "Pengali sensitivitas kamera otomatis saat tombol Scope (RMB) ditahan.",
            category = NoxoraFeatureCategory.AIM_CAMERA,
            iconRes = R.drawable.ic_node_view,
            supportsToggle = false,
            statusText = { ctx -> "${String.format("%.2fx", ctx.profile?.viewConfig?.adsSensitivityMultiplier ?: 0.65f)}" },
            isActive = { ctx -> (ctx.profile?.viewConfig?.adsSensitivityMultiplier ?: 1f) != 1f }
        ),
        NoxoraFeatureDef(
            id = "y_drag_boost",
            title = "Y-Axis Drag Headshot Boost",
            description = "Pengali responsivitas sumbu vertikal untuk tarikan drag shot yang lebih konsisten.",
            category = NoxoraFeatureCategory.AIM_CAMERA,
            iconRes = R.drawable.ic_node_view,
            supportsToggle = false,
            statusText = { ctx -> "${String.format("%.2fx", ctx.profile?.viewConfig?.yDragBoost ?: 1.0f)}" },
            isActive = { ctx -> (ctx.profile?.viewConfig?.yDragBoost ?: 1f) > 1.01f }
        ),
        NoxoraFeatureDef(
            id = "custom_cursor",
            title = "Custom Cursor Engine",
            description = "Kursor custom presisi tinggi dengan pilihan model, warna, kecepatan, dan transparansi.",
            category = NoxoraFeatureCategory.VISUAL_HUD,
            iconRes = R.drawable.ic_cursor_1,
            supportsToggle = false,
            statusText = { ctx -> "Speed ${String.format("%.1fx", ctx.overlayConfig.cursorSpeed)}" },
            isActive = { true }
        ),
        NoxoraFeatureDef(
            id = "macro_scheduler",
            title = "Macro Scheduler (1-1000 ms)",
            description = "Penjadwal makro multi-kanal presisi CLOCK_MONOTONIC bebas drift untuk interval 1 hingga 1000 ms.",
            category = NoxoraFeatureCategory.MAPPING_MACRO,
            iconRes = R.drawable.ic_node_macro,
            supportsToggle = false,
            statusText = { ctx ->
                val count = ctx.profile?.nodes?.count { it.type == MappingNodeType.MACRO } ?: 0
                "$count node makro"
            },
            isActive = { ctx -> (ctx.profile?.nodes?.any { it.type == MappingNodeType.MACRO }) == true }
        ),
        NoxoraFeatureDef(
            id = "visual_filter",
            title = "Visual Filter Overlay (Pengubah)",
            description = "Filter visual overlay non-interaktif dengan preset Terang, Gelap, Sore, dan Hujan adaptif.",
            category = NoxoraFeatureCategory.VISUAL_HUD,
            iconRes = R.drawable.ic_node_view,
            supportsToggle = true,
            statusText = { ctx ->
                val vf = ctx.profile?.visualFilter
                if (vf?.enabled == true) "${vf.presetId} (${vf.intensity}%)" else "Nonaktif"
            },
            isActive = { ctx -> ctx.profile?.visualFilter?.enabled == true },
            onToggle = { repo, prof, enabled ->
                if (prof != null) {
                    val preset = if (enabled && prof.visualFilter.presetId == "none") "bright" else prof.visualFilter.presetId
                    repo.saveProfile(prof.copy(visualFilter = prof.visualFilter.copy(enabled = enabled, presetId = preset)))
                }
            }
        ),
        NoxoraFeatureDef(
            id = "custom_crosshair",
            title = "Custom Crosshair Overlay",
            description = "Titik bidik custom di tengah layar dengan pilihan bentuk Dot, Cross, Circle, atau Cross+Dot.",
            category = NoxoraFeatureCategory.VISUAL_HUD,
            iconRes = R.drawable.ic_node_click,
            supportsToggle = true,
            statusText = { ctx ->
                val ch = ctx.overlayConfig.crosshair
                if (ch.enabled) ch.shape else "Nonaktif"
            },
            isActive = { ctx -> ctx.overlayConfig.crosshair.enabled },
            onToggle = { repo, _, enabled ->
                repo.updateOverlayConfig { it.copy(crosshair = it.crosshair.copy(enabled = enabled)) }
            }
        ),
        NoxoraFeatureDef(
            id = "keystroke_hud",
            title = "Keystroke HUD",
            description = "Menampilkan tombol keyboard dan mouse yang sedang ditekan di sudut layar.",
            category = NoxoraFeatureCategory.VISUAL_HUD,
            iconRes = R.drawable.ic_node_typing,
            supportsToggle = true,
            statusText = { ctx -> if (ctx.overlayConfig.keystrokeHudEnabled) "Aktif" else "Nonaktif" },
            isActive = { ctx -> ctx.overlayConfig.keystrokeHudEnabled },
            onToggle = { repo, _, enabled ->
                repo.updateOverlayConfig { it.copy(keystrokeHudEnabled = enabled) }
            }
        ),
        NoxoraFeatureDef(
            id = "telemetry_hud",
            title = "Telemetry & Performance HUD",
            description = "Monitor polling rate (Hz) dan latensi ring input secara real-time saat bermain.",
            category = NoxoraFeatureCategory.VISUAL_HUD,
            iconRes = R.drawable.ic_node_view,
            supportsToggle = true,
            statusText = { ctx -> if (ctx.overlayConfig.telemetryHudEnabled) "Aktif" else "Nonaktif" },
            isActive = { ctx -> ctx.overlayConfig.telemetryHudEnabled },
            onToggle = { repo, _, enabled ->
                repo.updateOverlayConfig { it.copy(telemetryHudEnabled = enabled) }
            }
        ),
        NoxoraFeatureDef(
            id = "match_timer_hud",
            title = "Match / Cooldown Timer HUD",
            description = "Penghitung waktu mini di overlay untuk rotasi zona atau cooldown skill.",
            category = NoxoraFeatureCategory.VISUAL_HUD,
            iconRes = R.drawable.ic_node_macro,
            supportsToggle = true,
            statusText = { ctx -> if (ctx.overlayConfig.matchTimerEnabled) "Aktif (${ctx.overlayConfig.matchTimerSeconds}d)" else "Nonaktif" },
            isActive = { ctx -> ctx.overlayConfig.matchTimerEnabled },
            onToggle = { repo, _, enabled ->
                repo.updateOverlayConfig { it.copy(matchTimerEnabled = enabled) }
            }
        ),
        NoxoraFeatureDef(
            id = "stealth_hud",
            title = "Stealth HUD (Hide Mapping)",
            description = "Menyembunyikan visual node mapping di layar saat bermain agar tampilan game bersih.",
            category = NoxoraFeatureCategory.MAPPING_MACRO,
            iconRes = R.drawable.ic_node_click,
            supportsToggle = true,
            statusText = { ctx -> if (ctx.overlayConfig.hideMappingVisuals) "Tersembunyi" else "Tampil" },
            isActive = { ctx -> ctx.overlayConfig.hideMappingVisuals },
            onToggle = { repo, _, enabled ->
                repo.updateOverlayConfig { it.copy(hideMappingVisuals = enabled) }
            }
        ),
        NoxoraFeatureDef(
            id = "display_override",
            title = "Display Override (Layar wm)",
            description = "Ubah resolusi & density layar sementara dengan timer pengaman revert otomatis 10 detik.",
            category = NoxoraFeatureCategory.DISPLAY_SYSTEM,
            iconRes = R.drawable.ic_storage,
            supportsToggle = false,
            statusText = { ctx ->
                val p = ctx.profile?.displayPreset
                if (p != null && p.presetId != "original") "Preset ${p.presetId}" else "Resolusi Asli"
            },
            isActive = { ctx ->
                val p = ctx.profile?.displayPreset
                p != null && p.presetId != "original"
            }
        ),
        NoxoraFeatureDef(
            id = "quick_presets",
            title = "Profile Manager & Quick Presets",
            description = "Terapkan template mapping siap pakai untuk Free Fire, PUBG Mobile, atau Mobile Legends.",
            category = NoxoraFeatureCategory.PROFILES_TOOLS,
            iconRes = R.drawable.ic_node_joystick,
            supportsToggle = false,
            statusText = { ctx -> ctx.profile?.displayName ?: "Default" },
            isActive = { ctx -> ctx.profile != null }
        ),
        NoxoraFeatureDef(
            id = "profile_share_backup",
            title = "Profile Share & Backup (.relic)",
            description = "Salin atau impor kode profil ringkas, impor JSON eksternal, dan backup ke Documents.",
            category = NoxoraFeatureCategory.PROFILES_TOOLS,
            iconRes = R.drawable.ic_storage,
            supportsToggle = true,
            statusText = { ctx -> if (ctx.overlayConfig.autoBackupEnabled) "Auto-Backup Aktif" else "Manual" },
            isActive = { ctx -> ctx.overlayConfig.autoBackupEnabled },
            onToggle = { repo, _, enabled ->
                repo.updateOverlayConfig { it.copy(autoBackupEnabled = enabled) }
            }
        ),
        NoxoraFeatureDef(
            id = "polling_rate_tester",
            title = "Mouse Polling Rate Tester",
            description = "Ukur frekuensi polling sensor mouse (Hz) dan kestabilan delta gerakan secara langsung.",
            category = NoxoraFeatureCategory.PROFILES_TOOLS,
            iconRes = R.drawable.ic_cursor_1,
            supportsToggle = false,
            statusText = { ctx -> "${ctx.nativeBridge.telemetry.value.eventsPerSec} ev/s" },
            isActive = { ctx -> ctx.nativeBridge.telemetry.value.eventsPerSec > 0 }
        ),
        NoxoraFeatureDef(
            id = "daemon_mode",
            title = "Daemon Launch Mode & Diagnostics",
            description = "Pilih jalur peluncuran daemon (Wireless ADB, Shizuku, atau Root) dan pantau status koneksi.",
            category = NoxoraFeatureCategory.DISPLAY_SYSTEM,
            iconRes = R.drawable.ic_storage,
            supportsToggle = true,
            statusText = { ctx ->
                val mode = ctx.overlayConfig.daemonLaunchMode
                val conn = if (ctx.nativeBridge.isDaemonRingsAttached()) "Terhubung" else "Standby"
                "$mode ($conn)"
            },
            isActive = { ctx -> ctx.overlayConfig.autoReconnectDaemon },
            onToggle = { repo, _, enabled ->
                repo.updateOverlayConfig { it.copy(autoReconnectDaemon = enabled) }
            }
        ),
        NoxoraFeatureDef(
            id = "battery_wakelock",
            title = "Battery Saver & WakeLock",
            description = "Matikan animasi latar berat untuk hemat baterai atau pertahankan CPU WakeLock saat bermain.",
            category = NoxoraFeatureCategory.DISPLAY_SYSTEM,
            iconRes = R.drawable.ic_storage,
            supportsToggle = true,
            statusText = { ctx -> if (ctx.overlayConfig.batterySaverEnabled) "Hemat Daya Aktif" else "Performa Penuh" },
            isActive = { ctx -> ctx.overlayConfig.batterySaverEnabled },
            onToggle = { repo, _, enabled ->
                repo.updateOverlayConfig { it.copy(batterySaverEnabled = enabled) }
            }
        ),
        NoxoraFeatureDef(
            id = "github_update_wizard",
            title = "GitHub Update & Setup Wizard",
            description = "Periksa versi APK terbaru di GitHub Releases dan lihat panduan setup awal perangkat.",
            category = NoxoraFeatureCategory.PROFILES_TOOLS,
            iconRes = R.drawable.ic_plus,
            supportsToggle = false,
            statusText = { ctx -> if (ctx.overlayConfig.onboardingCompleted) "Setup Selesai" else "Siap Dipandu" },
            isActive = { ctx -> ctx.overlayConfig.onboardingCompleted }
        )
    )
}

