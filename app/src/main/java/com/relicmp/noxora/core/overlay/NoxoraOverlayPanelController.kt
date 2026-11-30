package com.relicmp.noxora.core.overlay

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.relicmp.noxora.BuildConfig
import com.relicmp.noxora.R
import com.relicmp.noxora.core.daemon.AltDaemonLauncher
import com.relicmp.noxora.core.display.DisplayOverrideManager
import com.relicmp.noxora.core.nativeengine.NativeEngineBridge
import com.relicmp.noxora.core.service.RelicForegroundService
import com.relicmp.noxora.core.update.GitHubReleaseUpdater
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.MappingNodeData
import com.relicmp.noxora.data.model.MappingNodeType
import com.relicmp.noxora.data.model.OverlayCursorConfig
import com.relicmp.noxora.data.model.ViewConfigData
import com.relicmp.noxora.data.model.VisualFilterConfigData
import com.relicmp.noxora.data.repository.ProfileRepository
import com.relicmp.noxora.data.serializer.ProfileImportResult
import com.relicmp.noxora.data.serializer.ProfileSerializer
import com.relicmp.noxora.domain.display.DisplayPresetId
import com.relicmp.noxora.domain.filter.VisualFilterPresetRegistry
import com.relicmp.noxora.domain.presets.PresetTemplateId
import com.relicmp.noxora.domain.presets.QuickStartPresetCatalog
import com.relicmp.noxora.domain.qr.ProfileQrCodec
import com.relicmp.noxora.domain.validator.JoystickDirection
import com.relicmp.noxora.domain.validator.KeyCodeFormatter
import com.relicmp.noxora.ui.components.MotionSpring
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

enum class NoxoraSidebarTab(val label: String) {
    OVERVIEW("Overview"),
    ALL_FEATURES("All Features"),
    CATEGORIES("Categories"),
    FAVORITES("Favorites"),
    SETTINGS("Settings")
}

interface NoxoraMappingEditorBridge {
    fun getWorkingProfile(): GameProfileData?
    fun getSelectedNodeId(): String?
    fun selectNode(nodeId: String)
    fun addNode(type: MappingNodeType)
    fun deleteSelectedNode()
    fun updateSelectedNodeSize(sizeDp: Float)
    fun updateSelectedMacroInterval(intervalMs: Int)
    fun saveProfile()
    fun startKeyCaptureForNode(nodeId: String)
    fun startKeyCaptureForJoystick(nodeId: String, direction: JoystickDirection)
    fun startKeyCaptureForEditG()
    fun cancelKeyCapture()
    fun isKeyCaptureActive(): Boolean
    fun getCaptureRemainingSec(): Int
    fun duplicateSelectedNode()
    fun updateSelectedNodeCustomLabel(label: String)
    fun updateSelectedNodeCustomColor(colorArgb: Int)
    fun cycleCrosshairTheme()
    fun panicResetAll()
}

class NoxoraOverlayPanelController(
    private val context: Context,
    private val profileRepository: ProfileRepository,
    private val nativeBridge: NativeEngineBridge,
    private val displayOverrideManager: DisplayOverrideManager,
    private val serviceScope: CoroutineScope,
    private val onRequestFocus: (Boolean) -> Unit,
    private val onMinimize: () -> Unit,
    private val onClose: () -> Unit,
    private val onOverlayVisualsChanged: () -> Unit,
    private val onResetFloatingPosition: () -> Unit,
    private val mappingBridge: NoxoraMappingEditorBridge,
    private val onToggleCanvasEditMode: () -> Unit,
    private val isCanvasEditMode: () -> Boolean
) {
    private val d = context.resources.displayMetrics.density
    private val serializer = ProfileSerializer()
    private var activeTab = NoxoraSidebarTab.OVERVIEW
    private var activeFeatureId: String? = null
    private var searchQuery = ""
    private var rootView: View? = null

    fun bind(root: View) {
        rootView = root
        val headerLogo = root.findViewById<ImageView>(R.id.iv_noxora_header_logo)
        headerLogo.clipToOutline = true
        headerLogo.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: android.graphics.Outline) {
                outline.setOval(0, 0, v.width, v.height)
            }
        }

        val dm = context.resources.displayMetrics
        val widthDp = dm.widthPixels / d
        val sidebarScroll = root.findViewById<ScrollView>(R.id.scroll_noxora_sidebar)
        sidebarScroll.layoutParams = sidebarScroll.layoutParams.apply {
            width = ((if (widthDp < 480f) 104f else 118f) * d).toInt()
        }

        root.findViewById<View>(R.id.btn_noxora_minimize).setOnClickListener { onMinimize() }
        root.findViewById<View>(R.id.btn_noxora_close).setOnClickListener { showExitConfirmation() }

        val searchBox = root.findViewById<EditText>(R.id.et_noxora_search)
        searchBox.setOnTouchListener { _, _ ->
            onRequestFocus(true)
            false
        }
        searchBox.setOnFocusChangeListener { _, hasFocus -> onRequestFocus(hasFocus) }
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim().orEmpty()
                if (searchQuery.isNotEmpty() && activeTab == NoxoraSidebarTab.OVERVIEW) {
                    activeTab = NoxoraSidebarTab.ALL_FEATURES
                    renderSidebar()
                }
                activeFeatureId = null
                renderContent()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        renderAll()
    }

    fun openMappingEditor() {
        activeTab = NoxoraSidebarTab.ALL_FEATURES
        activeFeatureId = "mapping_canvas"
        renderAll()
    }

    fun renderAll() {
        val root = rootView ?: return
        val statusTv = root.findViewById<TextView>(R.id.tv_noxora_service_status)
        val dot = root.findViewById<View>(R.id.dot_noxora_service)
        val running = RelicForegroundService.isRunning.value
        statusTv.text = if (running) "Active" else "Standby"
        statusTv.setTextColor(if (running) 0xFF43CE91.toInt() else 0xFFA5A9B3.toInt())
        dot.alpha = if (running) 1f else 0.45f
        renderSidebar()
        renderContent()
    }

    private fun showExitConfirmation() {
        val root = rootView ?: return
        val container = root.findViewById<LinearLayout>(R.id.container_noxora_content)
        val pageTitle = root.findViewById<TextView>(R.id.tv_noxora_page_title)
        val pageCount = root.findViewById<TextView>(R.id.tv_noxora_page_count)
        pageTitle.text = "Konfirmasi Keluar"
        pageCount.text = "NOXORA"
        container.removeAllViews()

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_noxora_card)
            setPadding((14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * d).toInt() }
        }
        card.addView(TextView(context).apply {
            text = "Apakah kamu mau keluar dari aplikasi?"
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
        })
        card.addView(TextView(context).apply {
            text = "Overlay NOXORA dan service latar belakang akan dihentikan."
            textSize = 12f
            setTextColor(0xFFA5A9B3.toInt())
            setPadding(0, (6 * d).toInt(), 0, (12 * d).toInt())
        })
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        btnRow.addView(secondaryButton("Batal") {
            renderContent()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, (36 * d).toInt(), 1f).apply { marginEnd = (6 * d).toInt() }
        })
        btnRow.addView(accentButton("Ya, Keluar") {
            onClose()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, (36 * d).toInt(), 1f)
        })
        card.addView(btnRow)
        container.addView(card)
    }

    private fun renderSidebar() {
        val root = rootView ?: return
        val sidebar = root.findViewById<LinearLayout>(R.id.container_noxora_sidebar)
        sidebar.removeAllViews()
        for (tab in NoxoraSidebarTab.entries) {
            val selected = (tab == activeTab && activeFeatureId == null)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (4 * d).toInt() }
                if (selected) {
                    setBackgroundResource(R.drawable.bg_noxora_menu_selected)
                }
                setOnClickListener {
                    root.findViewById<EditText>(R.id.et_noxora_search)?.clearFocus()
                    onRequestFocus(false)
                    activeTab = tab
                    activeFeatureId = null
                    renderSidebar()
                    renderContent()
                }
            }
            val dot = View(context).apply {
                layoutParams = LinearLayout.LayoutParams((6 * d).toInt(), (6 * d).toInt()).apply {
                    marginEnd = (8 * d).toInt()
                }
                setBackgroundColor(if (selected) 0xFF627CE1.toInt() else 0xFF30333B.toInt())
            }
            val label = TextView(context).apply {
                text = tab.label
                textSize = 12f
                setTextColor(if (selected) 0xFFFFFFFF.toInt() else 0xFFA5A9B3.toInt())
                maxLines = 1
            }
            row.addView(dot)
            row.addView(label)
            sidebar.addView(row)
        }
    }

    private fun renderContent() {
        val root = rootView ?: return
        val container = root.findViewById<LinearLayout>(R.id.container_noxora_content)
        val pageTitle = root.findViewById<TextView>(R.id.tv_noxora_page_title)
        val pageCount = root.findViewById<TextView>(R.id.tv_noxora_page_count)
        container.removeAllViews()

        val featureId = activeFeatureId
        if (featureId != null) {
            val def = NoxoraOverlayFeatureRegistry.allFeatures.firstOrNull { it.id == featureId }
            if (def != null) {
                pageTitle.text = def.title
                pageCount.text = def.category.title
                renderFeatureSubmenu(container, def)
                return
            }
        }

        val stateCtx = currentStateContext()
        when (activeTab) {
            NoxoraSidebarTab.OVERVIEW -> {
                pageTitle.text = "Overview"
                pageCount.text = "${NoxoraOverlayFeatureRegistry.allFeatures.size} fitur"
                renderOverview(container, stateCtx)
            }
            NoxoraSidebarTab.ALL_FEATURES -> {
                val filtered = filterFeatures(NoxoraOverlayFeatureRegistry.allFeatures)
                pageTitle.text = if (searchQuery.isBlank()) "All Features" else "Hasil Pencarian"
                pageCount.text = "${filtered.size} fitur"
                filtered.forEach { container.addView(buildFeatureCard(it, stateCtx)) }
                if (filtered.isEmpty()) {
                    container.addView(emptyText("Tidak ada fitur yang cocok dengan \"$searchQuery\""))
                }
            }
            NoxoraSidebarTab.CATEGORIES -> {
                val filtered = filterFeatures(NoxoraOverlayFeatureRegistry.allFeatures)
                pageTitle.text = "Categories"
                pageCount.text = "${NoxoraFeatureCategory.entries.size} kategori"
                for (cat in NoxoraFeatureCategory.entries) {
                    val items = filtered.filter { it.category == cat }
                    if (items.isEmpty()) continue
                    container.addView(sectionHeader("${cat.title} (${items.size})"))
                    items.forEach { container.addView(buildFeatureCard(it, stateCtx)) }
                }
            }
            NoxoraSidebarTab.FAVORITES -> {
                val favIds = stateCtx.overlayConfig.favoriteFeatureIds.toSet()
                val favs = filterFeatures(NoxoraOverlayFeatureRegistry.allFeatures.filter { it.id in favIds })
                pageTitle.text = "Favorites"
                pageCount.text = "${favs.size} favorit"
                if (favs.isEmpty()) {
                    container.addView(emptyText("Belum ada fitur favorit. Ketuk bintang pada kartu fitur untuk menyimpan."))
                } else {
                    favs.forEach { container.addView(buildFeatureCard(it, stateCtx)) }
                }
            }
            NoxoraSidebarTab.SETTINGS -> {
                pageTitle.text = "Overlay Settings"
                pageCount.text = "UI Overlay"
                renderOverlaySettings(container, stateCtx.overlayConfig)
            }
        }
    }

    private fun renderOverview(container: LinearLayout, ctx: NoxoraFeatureStateContext) {
        val features = NoxoraOverlayFeatureRegistry.allFeatures
        val activeCount = features.count { it.isActive(ctx) }
        val favCount = ctx.overlayConfig.favoriteFeatureIds.size
        val hasOverlayPerm = Settings.canDrawOverlays(context)
        val serviceActive = RelicForegroundService.isRunning.value

        container.addView(buildInfoCard("Service Status", if (serviceActive) "Running" else "Standby", serviceActive))
        container.addView(buildInfoCard("Overlay Status", if (hasOverlayPerm) "Active" else "Permission Needed", hasOverlayPerm))
        container.addView(buildInfoCard("Daemon Connection", if (ctx.nativeBridge.isDaemonRingsAttached()) "Connected (SHM)" else "Standby", ctx.nativeBridge.isDaemonRingsAttached()))
        container.addView(buildInfoCard("Features Summary", "${features.size} Total | $activeCount Active | $favCount Favorites", true))

        container.addView(sectionHeader("Quick Access"))
        val quickRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * d).toInt() }
        }
        quickRow.addView(accentButton(if (isCanvasEditMode()) "Deactivate Edit Mode" else "Activate Edit Mode") {
            onToggleCanvasEditMode()
            renderContent()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, (36 * d).toInt(), 1f).apply { marginEnd = (6 * d).toInt() }
        })
        quickRow.addView(accentButton("All Features") {
            activeTab = NoxoraSidebarTab.ALL_FEATURES
            renderSidebar()
            renderContent()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, (36 * d).toInt(), 1f)
        })
        container.addView(quickRow)

        val quickRow2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * d).toInt() }
        }
        quickRow2.addView(secondaryButton("Ganti Tema Crosshair") {
            mappingBridge.cycleCrosshairTheme()
            renderContent()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, (34 * d).toInt(), 1f).apply { marginEnd = (6 * d).toInt() }
        })
        quickRow2.addView(secondaryButton("Panic Reset Darurat") {
            mappingBridge.panicResetAll()
            Toast.makeText(context, "Layar asli & input dipulihkan", Toast.LENGTH_SHORT).show()
            renderContent()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, (34 * d).toInt(), 1f)
        })
        container.addView(quickRow2)

        val recentIds = ctx.overlayConfig.recentFeatureIds
        val recents = recentIds.mapNotNull { id -> features.firstOrNull { it.id == id } }
        if (recents.isNotEmpty()) {
            container.addView(sectionHeader("Recently Used"))
            recents.take(4).forEach { container.addView(buildFeatureCard(it, ctx)) }
        }
    }

    private fun buildFeatureCard(def: NoxoraFeatureDef, ctx: NoxoraFeatureStateContext): View {
        val active = def.isActive(ctx)
        val isFav = def.id in ctx.overlayConfig.favoriteFeatureIds
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_noxora_card)
            setPadding((10 * d).toInt(), (9 * d).toInt(), (10 * d).toInt(), (9 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * d).toInt() }
            setOnClickListener { openFeatureSubmenu(def) }
        }

        val icon = ImageView(context).apply {
            setImageResource(def.iconRes)
            setColorFilter(if (active) 0xFF627CE1.toInt() else 0xFFA5A9B3.toInt())
            layoutParams = LinearLayout.LayoutParams((22 * d).toInt(), (22 * d).toInt()).apply {
                marginEnd = (10 * d).toInt()
            }
        }
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(TextView(context).apply {
            text = def.title
            textSize = 13f
            setTextColor(0xFFFFFFFF.toInt())
            maxLines = 1
        })
        textCol.addView(TextView(context).apply {
            text = def.statusText(ctx)
            textSize = 11f
            setTextColor(if (active) 0xFF43CE91.toInt() else 0xFFA5A9B3.toInt())
            maxLines = 1
        })

        card.addView(icon)
        card.addView(textCol)

        if (def.supportsToggle && def.onToggle != null) {
            val sw = SwitchMaterial(context).apply {
                isChecked = active
                setOnCheckedChangeListener { _, checked ->
                    def.onToggle.invoke(profileRepository, profileRepository.activeProfile.value, checked)
                    applyCurrentProfileToBridge()
                    onOverlayVisualsChanged()
                    renderContent()
                }
            }
            card.addView(sw)
        }

        val favBtn = TextView(context).apply {
            text = if (isFav) "★" else "☆"
            textSize = 15f
            setTextColor(if (isFav) 0xFF627CE1.toInt() else 0xFFA5A9B3.toInt())
            setPadding((8 * d).toInt(), (4 * d).toInt(), (6 * d).toInt(), (4 * d).toInt())
            setOnClickListener {
                toggleFavorite(def.id)
                renderContent()
            }
        }
        val chevron = TextView(context).apply {
            text = "›"
            textSize = 16f
            setTextColor(0xFFA5A9B3.toInt())
            setPadding((4 * d).toInt(), 0, (2 * d).toInt(), 0)
        }
        card.addView(favBtn)
        card.addView(chevron)
        return card
    }

    private fun openFeatureSubmenu(def: NoxoraFeatureDef) {
        activeFeatureId = def.id
        profileRepository.updateOverlayConfig { cfg ->
            val updated = (listOf(def.id) + cfg.recentFeatureIds.filter { it != def.id }).take(6)
            cfg.copy(recentFeatureIds = updated)
        }
        renderSidebar()
        renderContent()
    }

    private fun renderFeatureSubmenu(container: LinearLayout, def: NoxoraFeatureDef) {
        val ctx = currentStateContext()
        val backBtn = TextView(context).apply {
            text = "‹ Kembali"
            textSize = 12f
            setTextColor(0xFF627CE1.toInt())
            setPadding(0, 0, 0, (8 * d).toInt())
            setOnClickListener {
                activeFeatureId = null
                renderSidebar()
                renderContent()
            }
        }
        container.addView(backBtn)

        val headCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_noxora_card)
            setPadding((12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * d).toInt() }
        }
        headCard.addView(TextView(context).apply {
            text = def.description
            textSize = 12f
            setTextColor(0xFFA5A9B3.toInt())
        })
        headCard.addView(TextView(context).apply {
            text = "Status: ${def.statusText(ctx)}"
            textSize = 12f
            setTextColor(if (def.isActive(ctx)) 0xFF43CE91.toInt() else 0xFFFFFFFF.toInt())
            setPadding(0, (6 * d).toInt(), 0, 0)
        })
        if (def.supportsToggle && def.onToggle != null) {
            headCard.addView(SwitchMaterial(context).apply {
                text = "Aktifkan ${def.title}"
                setTextColor(0xFFFFFFFF.toInt())
                isChecked = def.isActive(ctx)
                setOnCheckedChangeListener { _, checked ->
                    def.onToggle.invoke(profileRepository, profileRepository.activeProfile.value, checked)
                    applyCurrentProfileToBridge()
                    onOverlayVisualsChanged()
                    renderContent()
                }
            })
        }
        container.addView(headCard)

        val profile = ctx.profile
        val cfg = ctx.overlayConfig
        when (def.id) {
            "mapping_canvas", "key_capture", "stealth_hud", "macro_scheduler" -> {
                renderMappingEditorSection(container)
            }
            "infinity_camera", "one_euro_filter", "aim_assist_pc", "edit_g_mode", "joystick_exclusion", "ads_scope_multiplier", "y_drag_boost" -> {
                if (profile != null) {
                    val vc = profile.viewConfig
                    container.addView(buildSlider("Sensitivity X", vc.sensitivityX, 0.5f, 10f, "%.1f") { v ->
                        saveViewConfig { it.copy(sensitivityX = v) }
                    })
                    container.addView(buildSlider("Sensitivity Y", vc.sensitivityY, 0.5f, 10f, "%.1f") { v ->
                        saveViewConfig { it.copy(sensitivityY = v) }
                    })
                    container.addView(buildSlider("Acceleration", vc.acceleration, 0f, 1.5f, "%.2f") { v ->
                        saveViewConfig { it.copy(acceleration = v) }
                    })
                    container.addView(buildSlider("One Euro Cutoff", vc.antiJitterMinCutoff, 0.2f, 5f, "%.1f") { v ->
                        saveViewConfig { it.copy(antiJitterMinCutoff = v) }
                    })
                    container.addView(buildSlider("ADS Scope Multiplier", vc.adsSensitivityMultiplier, 0.2f, 1.5f, "%.2fx") { v ->
                        saveViewConfig { it.copy(adsSensitivityMultiplier = v) }
                    })
                    container.addView(buildSlider("Y-Drag Boost", vc.yDragBoost, 0.5f, 2.0f, "%.2fx") { v ->
                        saveViewConfig { it.copy(yDragBoost = v) }
                    })
                    val stepRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = (8 * d).toInt() }
                    }
                    stepRow.addView(secondaryButton("Sens -0.2") {
                        saveViewConfig {
                            it.copy(
                                sensitivityX = (it.sensitivityX - 0.2f).coerceIn(0.5f, 10f),
                                sensitivityY = (it.sensitivityY - 0.2f).coerceIn(0.5f, 10f)
                            )
                        }
                        renderContent()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, (34 * d).toInt(), 1f).apply { marginEnd = (6 * d).toInt() }
                    })
                    stepRow.addView(secondaryButton("Sens +0.2") {
                        saveViewConfig {
                            it.copy(
                                sensitivityX = (it.sensitivityX + 0.2f).coerceIn(0.5f, 10f),
                                sensitivityY = (it.sensitivityY + 0.2f).coerceIn(0.5f, 10f)
                            )
                        }
                        renderContent()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, (34 * d).toInt(), 1f)
                    })
                    container.addView(stepRow)
                    container.addView(SwitchMaterial(context).apply {
                        text = "Haptic Ringan Saat Edit G"
                        setTextColor(0xFFFFFFFF.toInt())
                        isChecked = cfg.editGHapticEnabled
                        setOnCheckedChangeListener { _, checked ->
                            profileRepository.updateOverlayConfig { it.copy(editGHapticEnabled = checked) }
                        }
                    })
                    container.addView(secondaryButton("Reset View Config ke Default") {
                        saveViewConfig { ViewConfigData() }
                        renderContent()
                    })
                }
            }
            "custom_cursor" -> {
                container.addView(buildSlider("Cursor Speed", cfg.cursorSpeed, 0.2f, 4.0f, "%.1fx") { v ->
                    profileRepository.updateOverlayConfig { it.copy(cursorSpeed = v) }
                    applyCurrentProfileToBridge()
                })
                container.addView(buildSlider("Cursor Opacity", cfg.cursorOpacity, 0.2f, 1.0f, "%.0f%%", 100f) { v ->
                    profileRepository.updateOverlayConfig { it.copy(cursorOpacity = v) }
                    onOverlayVisualsChanged()
                })
                container.addView(secondaryButton("Ganti Model Kursor (${cfg.cursorModelId + 1}/6)") {
                    profileRepository.updateOverlayConfig { it.copy(cursorModelId = (it.cursorModelId + 1) % 6) }
                    onOverlayVisualsChanged()
                    renderContent()
                })
            }
            "visual_filter" -> {
                if (profile != null) {
                    val presets = listOf("none", "bright", "dark", "evening", "rain")
                    for (p in presets) {
                        container.addView(secondaryButton("Preset: $p") {
                            val updated = profile.copy(
                                visualFilter = profile.visualFilter.copy(enabled = p != "none", presetId = p)
                            )
                            profileRepository.saveProfile(updated)
                            onOverlayVisualsChanged()
                            renderContent()
                        })
                    }
                    container.addView(buildSlider("Intensitas Filter", profile.visualFilter.intensity.toFloat(), 0f, 100f, "%.0f%%") { v ->
                        val updated = profile.copy(visualFilter = profile.visualFilter.copy(intensity = v.toInt()))
                        profileRepository.saveProfile(updated)
                        onOverlayVisualsChanged()
                    })
                }
            }
            "custom_crosshair" -> {
                container.addView(sectionHeader("Tema Crosshair"))
                val themes = com.relicmp.noxora.ui.components.CrosshairOverlayView.THEME_NAMES
                themes.chunked(2).forEach { pair ->
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = (6 * d).toInt() }
                    }
                    pair.forEachIndexed { idx, (id, label) ->
                        val activeTheme = (cfg.crosshair.shape == id)
                        val btn = if (activeTheme) {
                            accentButton(label) {
                                profileRepository.updateOverlayConfig { it.copy(crosshair = it.crosshair.copy(enabled = true, shape = id)) }
                                onOverlayVisualsChanged()
                                renderContent()
                            }
                        } else {
                            secondaryButton(label) {
                                profileRepository.updateOverlayConfig { it.copy(crosshair = it.crosshair.copy(enabled = true, shape = id)) }
                                onOverlayVisualsChanged()
                                renderContent()
                            }
                        }
                        btn.layoutParams = LinearLayout.LayoutParams(0, (34 * d).toInt(), 1f).apply {
                            if (idx == 0 && pair.size > 1) marginEnd = (6 * d).toInt()
                        }
                        row.addView(btn)
                    }
                    container.addView(row)
                }

                container.addView(sectionHeader("Warna Crosshair"))
                val colors = listOf(
                    0xFF00FF88.toInt(),
                    0xFFFF3B30.toInt(),
                    0xFF00E5FF.toInt(),
                    0xFFFFD60A.toInt(),
                    0xFFFFFFFF.toInt(),
                    0xFFFF8A14.toInt(),
                    0xFFBF5AF2.toInt(),
                    0xFFFF2D55.toInt()
                )
                val colorRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (8 * d).toInt() }
                }
                for (c in colors) {
                    val selected = (cfg.crosshair.colorArgb == c)
                    val swatch = View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, (26 * d).toInt(), 1f).apply {
                            marginEnd = (4 * d).toInt()
                        }
                        setBackgroundColor(c)
                        alpha = if (selected) 1f else 0.55f
                        setOnClickListener {
                            profileRepository.updateOverlayConfig { it.copy(crosshair = it.crosshair.copy(colorArgb = c)) }
                            onOverlayVisualsChanged()
                            renderContent()
                        }
                    }
                    colorRow.addView(swatch)
                }
                container.addView(colorRow)

                container.addView(buildSlider("Ukuran Crosshair", cfg.crosshair.sizeDp, 8f, 48f, "%.0f dp") { v ->
                    profileRepository.updateOverlayConfig { it.copy(crosshair = it.crosshair.copy(sizeDp = v)) }
                    onOverlayVisualsChanged()
                })
                container.addView(buildSlider("Ketebalan Garis", cfg.crosshair.thicknessDp, 1f, 6f, "%.1f dp") { v ->
                    profileRepository.updateOverlayConfig { it.copy(crosshair = it.crosshair.copy(thicknessDp = v)) }
                    onOverlayVisualsChanged()
                })
                container.addView(buildSlider("Offset Horizontal (X)", cfg.crosshair.offsetXDp, -20f, 20f, "%.0f dp") { v ->
                    profileRepository.updateOverlayConfig { it.copy(crosshair = it.crosshair.copy(offsetXDp = v)) }
                    onOverlayVisualsChanged()
                })
                container.addView(buildSlider("Offset Vertikal (Y)", cfg.crosshair.offsetYDp, -20f, 20f, "%.0f dp") { v ->
                    profileRepository.updateOverlayConfig { it.copy(crosshair = it.crosshair.copy(offsetYDp = v)) }
                    onOverlayVisualsChanged()
                })
                container.addView(buildSlider("Opasitas Crosshair", cfg.crosshair.opacity, 0.2f, 1.0f, "%.0f%%", 100f) { v ->
                    profileRepository.updateOverlayConfig { it.copy(crosshair = it.crosshair.copy(opacity = v)) }
                    onOverlayVisualsChanged()
                })
                container.addView(SwitchMaterial(context).apply {
                    text = "Visual Fire Feedback (Efek Tembak)"
                    setTextColor(0xFFFFFFFF.toInt())
                    isChecked = cfg.crosshair.fireFeedbackEnabled
                    setOnCheckedChangeListener { _, checked ->
                        profileRepository.updateOverlayConfig { it.copy(crosshair = it.crosshair.copy(fireFeedbackEnabled = checked)) }
                        onOverlayVisualsChanged()
                    }
                })
                container.addView(SwitchMaterial(context).apply {
                    text = "Crosshair RGB Pulse"
                    setTextColor(0xFFFFFFFF.toInt())
                    isChecked = cfg.crosshair.rgbPulseEnabled
                    setOnCheckedChangeListener { _, checked ->
                        profileRepository.updateOverlayConfig { it.copy(crosshair = it.crosshair.copy(rgbPulseEnabled = checked)) }
                        onOverlayVisualsChanged()
                    }
                })
                container.addView(SwitchMaterial(context).apply {
                    text = "Hanya Muncul Saat Mode Aim/View"
                    setTextColor(0xFFFFFFFF.toInt())
                    isChecked = cfg.crosshair.showOnlyInViewMode
                    setOnCheckedChangeListener { _, checked ->
                        profileRepository.updateOverlayConfig { it.copy(crosshair = it.crosshair.copy(showOnlyInViewMode = checked)) }
                        onOverlayVisualsChanged()
                    }
                })
                container.addView(secondaryButton("Reset Crosshair ke Default") {
                    profileRepository.updateOverlayConfig { it.copy(crosshair = com.relicmp.noxora.data.model.CrosshairConfigData(enabled = true)) }
                    onOverlayVisualsChanged()
                    renderContent()
                })
            }
            "display_override" -> {
                container.addView(secondaryButton("Preset 70%") {
                    serviceScope.launch {
                        displayOverrideManager.applyPreset(DisplayPresetId.PCT_70, 0, 0, 0)
                        renderContent()
                    }
                })
                container.addView(secondaryButton("Preset 80%") {
                    serviceScope.launch {
                        displayOverrideManager.applyPreset(DisplayPresetId.PCT_80, 0, 0, 0)
                        renderContent()
                    }
                })
                container.addView(accentButton("Kembalikan Resolusi Asli") {
                    displayOverrideManager.restoreOriginalAsync("Overlay Control Center")
                    renderContent()
                })
            }
            "quick_presets" -> {
                for (tpl in PresetTemplateId.entries) {
                    container.addView(secondaryButton("Terapkan: ${tpl.title}") {
                        val preset = QuickStartPresetCatalog.buildPreset(tpl)
                        profileRepository.saveProfile(preset)
                        profileRepository.selectActiveProfile(preset.id)
                        applyCurrentProfileToBridge()
                        onOverlayVisualsChanged()
                        Toast.makeText(context, "Preset ${tpl.title} aktif", Toast.LENGTH_SHORT).show()
                        renderContent()
                    })
                }
            }
            "profile_share_backup" -> {
                container.addView(accentButton("Salin Kode Profil (.relic)") {
                    if (profile != null) {
                        val code = ProfileQrCodec.encodeShareString(serializer.exportToJson(profile))
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("NOXORA", code))
                        Toast.makeText(context, "Kode profil disalin", Toast.LENGTH_SHORT).show()
                    }
                })
                if (profile != null) {
                    val code = ProfileQrCodec.encodeShareString(serializer.exportToJson(profile))
                    val qrBmp = ProfileQrCodec.renderQrMatrixBitmap(code, (130 * d).toInt())
                    val qrView = ImageView(context).apply {
                        setImageBitmap(qrBmp)
                        layoutParams = LinearLayout.LayoutParams((130 * d).toInt(), (130 * d).toInt()).apply {
                            gravity = Gravity.CENTER_HORIZONTAL
                            topMargin = (6 * d).toInt()
                            bottomMargin = (8 * d).toInt()
                        }
                    }
                    container.addView(qrView)
                }
                container.addView(secondaryButton("Backup ke Documents") {
                    val file = QuickStartPresetCatalog.backupProfilesToDocuments(context, profileRepository.profiles.value, serializer)
                    Toast.makeText(context, if (file != null) "Tersimpan: ${file.name}" else "Gagal backup", Toast.LENGTH_SHORT).show()
                })
            }
            "daemon_mode" -> {
                for (mode in listOf("ADB", "SHIZUKU", "ROOT")) {
                    container.addView(secondaryButton("Mode: $mode") {
                        profileRepository.updateOverlayConfig { it.copy(daemonLaunchMode = mode) }
                        renderContent()
                    })
                }
            }
            "github_update_wizard" -> {
                container.addView(accentButton("Cek Update APK (GitHub)") {
                    serviceScope.launch {
                        val res = GitHubReleaseUpdater.checkLatestRelease(BuildConfig.VERSION_NAME)
                        res.onSuccess { info ->
                            Toast.makeText(context, "Terbaru: ${info.latestTag}", Toast.LENGTH_SHORT).show()
                            val i = Intent(Intent.ACTION_VIEW, Uri.parse(info.releaseUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(i) }
                        }.onFailure {
                            Toast.makeText(context, "Gagal cek update", Toast.LENGTH_SHORT).show()
                        }
                    }
                })
            }
        }
    }

    private fun renderMappingEditorSection(container: LinearLayout) {
        container.addView(accentButton(if (isCanvasEditMode()) "Deactivate Edit Mode" else "Activate Edit Mode (Auto-Minimize)") {
            onToggleCanvasEditMode()
            renderContent()
        })

        val cfg = profileRepository.overlayConfig.value
        container.addView(SwitchMaterial(context).apply {
            text = "Snap-to-Grid Saat Geser Node"
            setTextColor(0xFFFFFFFF.toInt())
            isChecked = cfg.snapGridEnabled
            setOnCheckedChangeListener { _, checked ->
                profileRepository.updateOverlayConfig { it.copy(snapGridEnabled = checked) }
            }
        })
        container.addView(SwitchMaterial(context).apply {
            text = "Indikator Sentuhan Kalibrasi"
            setTextColor(0xFFFFFFFF.toInt())
            isChecked = cfg.touchIndicatorEnabled
            setOnCheckedChangeListener { _, checked ->
                profileRepository.updateOverlayConfig { it.copy(touchIndicatorEnabled = checked) }
            }
        })

        val row1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (6 * d).toInt() }
        }
        listOf(
            "+ Click" to MappingNodeType.CLICK,
            "+ Macro" to MappingNodeType.MACRO,
            "+ View" to MappingNodeType.VIEW,
            "+ Joystick" to MappingNodeType.JOYSTICK
        ).forEachIndexed { idx, (label, type) ->
            row1.addView(secondaryButton(label) {
                mappingBridge.addNode(type)
                renderContent()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, (34 * d).toInt(), 1f).apply {
                    if (idx < 3) marginEnd = (4 * d).toInt()
                }
            })
        }
        container.addView(row1)

        val row2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * d).toInt() }
        }
        listOf(
            "+ Typing" to MappingNodeType.TYPING_MODE,
            "+ Swipe" to MappingNodeType.SWIPE,
            "+ Radial" to MappingNodeType.RADIAL_MENU
        ).forEachIndexed { idx, (label, type) ->
            row2.addView(secondaryButton(label) {
                mappingBridge.addNode(type)
                renderContent()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, (34 * d).toInt(), 1f).apply {
                    if (idx < 2) marginEnd = (4 * d).toInt()
                }
            })
        }
        container.addView(row2)

        if (mappingBridge.isKeyCaptureActive()) {
            val banner = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_noxora_menu_selected)
                setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * d).toInt() }
            }
            banner.addView(TextView(context).apply {
                text = "Tekan tombol keyboard/mouse... (${mappingBridge.getCaptureRemainingSec()} dtk)"
                textSize = 12f
                setTextColor(0xFFFFFFFF.toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            banner.addView(secondaryButton("Batal") {
                mappingBridge.cancelKeyCapture()
                renderContent()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (32 * d).toInt())
            })
            container.addView(banner)
        }

        val working = mappingBridge.getWorkingProfile()
        val selectedId = mappingBridge.getSelectedNodeId()
        if (working != null) {
            container.addView(sectionHeader("Daftar Node (${working.nodes.size})"))
            for (node in working.nodes) {
                val keyLabel = when (node.type) {
                    MappingNodeType.JOYSTICK -> "${KeyCodeFormatter.labelFor(node.keyUp)}/${KeyCodeFormatter.labelFor(node.keyLeft)}/${KeyCodeFormatter.labelFor(node.keyDown)}/${KeyCodeFormatter.labelFor(node.keyRight)}"
                    MappingNodeType.VIEW -> "EditG ${KeyCodeFormatter.labelFor(working.viewConfig.editGKeyCode)}"
                    else -> KeyCodeFormatter.labelFor(node.keyCode)
                }
                val isSelected = (node.id == selectedId)
                val itemBtn = Button(context).apply {
                    text = "${node.type.name} • $keyLabel (Slot ${node.slotId})"
                    isAllCaps = false
                    textSize = 12f
                    setTextColor(Color.WHITE)
                    setBackgroundResource(if (isSelected) R.drawable.bg_noxora_menu_selected else R.drawable.bg_noxora_card)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (36 * d).toInt()
                    ).apply { bottomMargin = (4 * d).toInt() }
                    setOnClickListener {
                        mappingBridge.selectNode(node.id)
                        renderContent()
                    }
                }
                container.addView(itemBtn)
            }

            val selectedNode = working.nodes.firstOrNull { it.id == selectedId }
            if (selectedNode != null) {
                container.addView(sectionHeader("Konfigurasi Node: ${selectedNode.type.name}"))
                container.addView(buildInfoCard(
                    "Posisi & Slot",
                    "X=${(selectedNode.xNorm * 100).toInt()}% Y=${(selectedNode.yNorm * 100).toInt()}% • Slot ${selectedNode.slotId}",
                    true
                ))

                when (selectedNode.type) {
                    MappingNodeType.JOYSTICK -> {
                        val jRow = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = (6 * d).toInt() }
                        }
                        listOf(
                            "Atas: ${KeyCodeFormatter.labelFor(selectedNode.keyUp)}" to JoystickDirection.UP,
                            "Kiri: ${KeyCodeFormatter.labelFor(selectedNode.keyLeft)}" to JoystickDirection.LEFT,
                            "Bawah: ${KeyCodeFormatter.labelFor(selectedNode.keyDown)}" to JoystickDirection.DOWN,
                            "Kanan: ${KeyCodeFormatter.labelFor(selectedNode.keyRight)}" to JoystickDirection.RIGHT
                        ).forEachIndexed { idx, (lbl, dir) ->
                            jRow.addView(secondaryButton(lbl) {
                                mappingBridge.startKeyCaptureForJoystick(selectedNode.id, dir)
                                renderContent()
                            }.apply {
                                layoutParams = LinearLayout.LayoutParams(0, (34 * d).toInt(), 1f).apply {
                                    if (idx < 3) marginEnd = (4 * d).toInt()
                                }
                            })
                        }
                        container.addView(jRow)
                    }
                    MappingNodeType.VIEW -> {
                        container.addView(accentButton("Ganti Tombol Edit G: ${KeyCodeFormatter.labelFor(working.viewConfig.editGKeyCode)}") {
                            mappingBridge.startKeyCaptureForEditG()
                            renderContent()
                        })
                    }
                    else -> {
                        container.addView(accentButton("Change / Capture Key (${KeyCodeFormatter.labelFor(selectedNode.keyCode)})") {
                            mappingBridge.startKeyCaptureForNode(selectedNode.id)
                            renderContent()
                        })
                    }
                }

                if (selectedNode.type == MappingNodeType.MACRO) {
                    container.addView(buildSlider("Macro Interval", selectedNode.macroIntervalMs.toFloat(), 1f, 1000f, "%.0f ms") { v ->
                        mappingBridge.updateSelectedMacroInterval(v.toInt().coerceIn(1, 1000))
                    })
                }

                container.addView(buildSlider("Ukuran Node", selectedNode.sizeDp, 36f, 120f, "%.0f dp") { v ->
                    mappingBridge.updateSelectedNodeSize(v)
                })

                container.addView(sectionHeader("Label & Warna Custom Node"))
                val lblRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (6 * d).toInt() }
                }
                listOf("Tembak", "Gloo", "Scope", "Lompat", "").forEachIndexed { idx, lbl ->
                    lblRow.addView(secondaryButton(if (lbl.isEmpty()) "Reset" else lbl) {
                        mappingBridge.updateSelectedNodeCustomLabel(lbl)
                        renderContent()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, (32 * d).toInt(), 1f).apply {
                            if (idx < 4) marginEnd = (4 * d).toInt()
                        }
                    })
                }
                container.addView(lblRow)

                val nodeColors = listOf(0, 0xFF627CE1.toInt(), 0xFF43CE91.toInt(), 0xFFFF8A14.toInt(), 0xFFFF3B30.toInt(), 0xFF00E5FF.toInt())
                val nColorRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (8 * d).toInt() }
                }
                for (nc in nodeColors) {
                    nColorRow.addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, (24 * d).toInt(), 1f).apply { marginEnd = (4 * d).toInt() }
                        setBackgroundColor(if (nc == 0) 0xFF30333B.toInt() else nc)
                        alpha = if (selectedNode.customColorArgb == nc) 1f else 0.55f
                        setOnClickListener {
                            mappingBridge.updateSelectedNodeCustomColor(nc)
                            renderContent()
                        }
                    })
                }
                container.addView(nColorRow)

                val actRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = (6 * d).toInt() }
                }
                actRow.addView(accentButton("Save") {
                    mappingBridge.saveProfile()
                    Toast.makeText(context, "Mapping tersimpan", Toast.LENGTH_SHORT).show()
                    renderContent()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, (36 * d).toInt(), 1f).apply { marginEnd = (4 * d).toInt() }
                })
                actRow.addView(secondaryButton("Duplikat") {
                    mappingBridge.duplicateSelectedNode()
                    renderContent()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, (36 * d).toInt(), 1f).apply { marginEnd = (4 * d).toInt() }
                })
                actRow.addView(secondaryButton("Delete") {
                    mappingBridge.deleteSelectedNode()
                    renderContent()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, (36 * d).toInt(), 1f)
                })
                container.addView(actRow)
            }
        }
    }

    private fun renderOverlaySettings(container: LinearLayout, cfg: OverlayCursorConfig) {
        container.addView(buildSlider("Floating Icon Size", cfg.floatingIconSizeDp, 40f, 72f, "%.0f dp") { v ->
            profileRepository.updateOverlayConfig { it.copy(floatingIconSizeDp = v) }
            onOverlayVisualsChanged()
        })
        container.addView(buildSlider("Floating Icon Opacity", cfg.handleOpacity, 0.3f, 1.0f, "%.0f%%", 100f) { v ->
            profileRepository.updateOverlayConfig { it.copy(handleOpacity = v) }
            onOverlayVisualsChanged()
        })
        container.addView(secondaryButton("Panel Size: ${cfg.panelSizeMode} (Ketuk untuk ganti)") {
            val modes = listOf("COMPACT", "STANDARD", "LARGE")
            val next = modes[(modes.indexOf(cfg.panelSizeMode) + 1) % modes.size]
            profileRepository.updateOverlayConfig { it.copy(panelSizeMode = next) }
            onOverlayVisualsChanged()
            renderContent()
        })
        container.addView(buildSlider("Panel Opacity", cfg.panelOpacity, 0.65f, 1.0f, "%.0f%%", 100f) { v ->
            profileRepository.updateOverlayConfig { it.copy(panelOpacity = v) }
            onOverlayVisualsChanged()
        })
        val snapSwitch = SwitchMaterial(context).apply {
            text = "Snap to Screen Edge"
            setTextColor(0xFFFFFFFF.toInt())
            isChecked = cfg.snapToEdgeEnabled
            setOnCheckedChangeListener { _, checked ->
                profileRepository.updateOverlayConfig { it.copy(snapToEdgeEnabled = checked) }
            }
        }
        container.addView(snapSwitch)
        container.addView(accentButton("Reset Overlay Position") {
            onResetFloatingPosition()
            Toast.makeText(context, "Posisi floating logo direset", Toast.LENGTH_SHORT).show()
        })
    }

    private fun buildInfoCard(label: String, value: String, active: Boolean): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_noxora_card)
            setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * d).toInt() }
        }
        card.addView(TextView(context).apply {
            text = label
            textSize = 12f
            setTextColor(0xFFA5A9B3.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        card.addView(TextView(context).apply {
            text = value
            textSize = 12f
            setTextColor(if (active) 0xFF43CE91.toInt() else 0xFFFFFFFF.toInt())
        })
        return card
    }

    private fun buildSlider(
        title: String,
        current: Float,
        min: Float,
        max: Float,
        fmt: String,
        displayScale: Float = 1f,
        onChange: (Float) -> Unit
    ): View {
        val wrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_noxora_card)
            setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * d).toInt() }
        }
        val tv = TextView(context).apply {
            text = "$title: ${String.format(fmt, current * displayScale)}"
            textSize = 12f
            setTextColor(0xFFFFFFFF.toInt())
        }
        val sb = SeekBar(context).apply {
            this.max = 100
            progress = (((current - min) / (max - min).coerceAtLeast(0.01f)) * 100f).toInt().coerceIn(0, 100)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val v = min + (p / 100f) * (max - min)
                    tv.text = "$title: ${String.format(fmt, v * displayScale)}"
                    onChange(v)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        wrap.addView(tv)
        wrap.addView(sb)
        return wrap
    }

    private fun sectionHeader(title: String): View = TextView(context).apply {
        text = title
        textSize = 12f
        setTextColor(0xFF627CE1.toInt())
        setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt())
    }

    private fun emptyText(msg: String): View = TextView(context).apply {
        text = msg
        textSize = 12f
        setTextColor(0xFFA5A9B3.toInt())
        setPadding((4 * d).toInt(), (12 * d).toInt(), (4 * d).toInt(), (12 * d).toInt())
    }

    private fun accentButton(label: String, onClick: () -> Unit): Button = Button(context).apply {
        text = label
        isAllCaps = false
        textSize = 11f
        maxLines = 1
        minWidth = 0
        minimumWidth = 0
        setPadding((6 * d).toInt(), 0, (6 * d).toInt(), 0)
        setTextColor(Color.WHITE)
        setBackgroundResource(R.drawable.bg_noxora_accent_btn)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            (38 * d).toInt()
        ).apply { bottomMargin = (8 * d).toInt() }
        setOnClickListener { onClick() }
    }

    private fun secondaryButton(label: String, onClick: () -> Unit): Button = Button(context).apply {
        text = label
        isAllCaps = false
        textSize = 11f
        maxLines = 1
        minWidth = 0
        minimumWidth = 0
        setPadding((6 * d).toInt(), 0, (6 * d).toInt(), 0)
        setTextColor(Color.WHITE)
        setBackgroundResource(R.drawable.bg_noxora_card)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            (36 * d).toInt()
        ).apply { bottomMargin = (6 * d).toInt() }
        setOnClickListener { onClick() }
    }

    private fun filterFeatures(list: List<NoxoraFeatureDef>): List<NoxoraFeatureDef> {
        if (searchQuery.isBlank()) return list
        val q = searchQuery.lowercase()
        return list.filter {
            it.title.lowercase().contains(q) ||
                it.category.title.lowercase().contains(q) ||
                it.description.lowercase().contains(q)
        }
    }

    private fun toggleFavorite(id: String) {
        profileRepository.updateOverlayConfig { cfg ->
            val next = if (id in cfg.favoriteFeatureIds) {
                cfg.favoriteFeatureIds - id
            } else {
                cfg.favoriteFeatureIds + id
            }
            cfg.copy(favoriteFeatureIds = next)
        }
    }

    private fun saveViewConfig(transform: (ViewConfigData) -> ViewConfigData) {
        val active = profileRepository.activeProfile.value ?: return
        val updated = active.copy(viewConfig = transform(active.viewConfig))
        profileRepository.saveProfile(updated)
        applyCurrentProfileToBridge()
    }

    private fun applyCurrentProfileToBridge() {
        val active = profileRepository.activeProfile.value ?: return
        nativeBridge.applyProfile(active, profileRepository.overlayConfig.value.cursorSpeed)
    }

    private fun currentStateContext(): NoxoraFeatureStateContext = NoxoraFeatureStateContext(
        profile = profileRepository.activeProfile.value,
        overlayConfig = profileRepository.overlayConfig.value,
        nativeBridge = nativeBridge
    )
}

