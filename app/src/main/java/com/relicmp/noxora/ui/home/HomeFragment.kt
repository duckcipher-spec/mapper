package com.relicmp.noxora.ui.home

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.relicmp.noxora.R
import com.relicmp.noxora.RelicApplication
import com.relicmp.noxora.core.service.RelicForegroundService
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.databinding.FragmentHomeBinding
import com.relicmp.noxora.databinding.ItemGameCardBinding
import com.relicmp.noxora.domain.game.DetectedAppInfo
import com.relicmp.noxora.domain.session.SessionEvent
import com.relicmp.noxora.ui.components.GlassDialog
import com.relicmp.noxora.ui.components.GlassListRow
import com.relicmp.noxora.ui.components.RingProgressButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = requireNotNull(_binding)
    private var homeFeatureController: HomeFeatureController? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val container = RelicApplication.from(requireContext()).container

        binding.btnAddGame.setOnClickListener {
            showAutoDetectedAppPickerDialog()
        }

        val controller = HomeFeatureController(
            context = requireContext(),
            scope = viewLifecycleOwner.lifecycleScope,
            onProfilesRefresh = { renderProfiles(container.profileRepository.profiles.value) },
            onLaunchGame = { profile -> showHowToPlayDialog(profile) }
        )
        homeFeatureController = controller
        val homeRoot = (binding.root as? android.widget.ScrollView)?.getChildAt(0) as? ViewGroup
        if (homeRoot != null) {
            controller.attachTopBars(homeRoot)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                container.profileRepository.profiles.collectLatest { list ->
                    renderProfiles(list)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        homeFeatureController?.refreshReadinessStatus()
    }

    override fun onDestroyView() {
        homeFeatureController = null
        _binding = null
        super.onDestroyView()
    }

    private fun renderProfiles(profiles: List<GameProfileData>) {
        val ctx = requireContext()
        val container = RelicApplication.from(ctx).container
        val detector = container.freeFireDetector
        val ordered = homeFeatureController?.filterAndSortProfiles(profiles) ?: profiles
        val isGrid = container.profileRepository.overlayConfig.value.homeGridMode
        binding.cardHomeEmpty.visibility = if (ordered.isEmpty()) View.VISIBLE else View.GONE
        binding.containerGameCards.removeAllViews()

        val d = resources.displayMetrics.density
        var rowPair: LinearLayout? = null
        ordered.forEachIndexed { idx, profile ->
            val cardBinding = ItemGameCardBinding.inflate(layoutInflater, binding.containerGameCards, false)
            cardBinding.tvGameName.text = profile.displayName
            cardBinding.tvGamePkg.text = profile.packageName
            cardBinding.tvGameNodes.text = homeFeatureController?.formatCardSummary(profile)
                ?: getString(R.string.home_card_nodes_count, profile.nodes.size)
            cardBinding.tvGamePlayChip.visibility = if (isGrid) View.GONE else View.VISIBLE
            val appIcon = detector.loadAppIcon(profile.packageName)
            if (appIcon != null) {
                cardBinding.frameGameIcon.background = null
                cardBinding.ivGameIcon.imageTintList = null
                cardBinding.ivGameIcon.layoutParams = cardBinding.ivGameIcon.layoutParams.apply {
                    width = ViewGroup.LayoutParams.MATCH_PARENT
                    height = ViewGroup.LayoutParams.MATCH_PARENT
                }
                cardBinding.ivGameIcon.setImageDrawable(appIcon)
            }
            cardBinding.gameCardClickable.setOnClickListener {
                showHowToPlayDialog(profile)
            }
            cardBinding.btnGameMenu.setOnClickListener { anchor ->
                homeFeatureController?.showCardContextMenu(anchor, profile, profiles)
            }

            if (isGrid) {
                if (idx % 2 == 0) {
                    rowPair = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                    }
                    binding.containerGameCards.addView(rowPair)
                }
                cardBinding.root.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx % 2 == 0) marginEnd = (8 * d).toInt()
                }
                rowPair?.addView(cardBinding.root)
            } else {
                binding.containerGameCards.addView(cardBinding.root)
            }
        }
    }

    private fun showAutoDetectedAppPickerDialog() {
        val ctx = requireContext()
        val container = RelicApplication.from(ctx).container
        val dialog = GlassDialog(ctx)
        val dialogView = layoutInflater.inflate(R.layout.dialog_game_picker, null)
        dialog.setContentView(dialogView)

        val searchInput = dialogView.findViewById<EditText>(R.id.et_app_search)
        val listContainer = dialogView.findViewById<LinearLayout>(R.id.container_detected_games)
        dialogView.findViewById<Button>(R.id.btn_picker_cancel).setOnClickListener {
            dialog.dismiss()
        }

        var allDetected: List<DetectedAppInfo> = emptyList()
        var filterMode = 0
        val filterRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            val pad = (4 * resources.displayMetrics.density).toInt()
            setPadding(0, pad, 0, pad)
        }
        (searchInput.parent as? ViewGroup)?.let { parent ->
            val idx = (parent.indexOfChild(searchInput) + 1).coerceIn(0, parent.childCount)
            parent.addView(filterRow, idx)
        }

        fun renderFiltered(query: String) {
            listContainer.removeAllViews()
            val q = query.trim().lowercase()
            val existingPkgs = container.profileRepository.profiles.value.map { it.packageName }.toSet()
            val modeFiltered = when (filterMode) {
                1 -> allDetected.filter { it.isFreeFireTarget || it.packageName.contains("game") || it.packageName.contains("tencent") || it.packageName.contains("mobile.legends") }
                2 -> allDetected.filter { it.packageName !in existingPkgs }
                else -> allDetected
            }
            val filtered = if (q.isEmpty()) {
                modeFiltered
            } else {
                modeFiltered.filter {
                    it.displayName.lowercase().contains(q) || it.packageName.lowercase().contains(q)
                }
            }
            if (filtered.isEmpty()) {
                val emptyText = TextView(ctx).apply {
                    text = getString(R.string.home_picker_empty_search)
                    setTextAppearance(R.style.TextAppearance_Relic_Body)
                    setPadding(8, 20, 8, 20)
                }
                listContainer.addView(emptyText)
                return
            }

            val pinned = filtered.filter { it.isFreeFireTarget }
            val others = filtered.filterNot { it.isFreeFireTarget }

            if (pinned.isNotEmpty()) {
                listContainer.addView(buildSectionLabel(getString(R.string.home_picker_section_ff)))
                for (app in pinned) {
                    listContainer.addView(buildAppRow(app) {
                        container.profileRepository.addGameIfMissing(app.packageName, app.displayName)
                        dialog.dismiss()
                    })
                }
            }

            if (others.isNotEmpty()) {
                listContainer.addView(buildSectionLabel(getString(R.string.home_picker_section_all, others.size)))
                for (app in others) {
                    listContainer.addView(buildAppRow(app) {
                        container.profileRepository.addGameIfMissing(app.packageName, app.displayName)
                        dialog.dismiss()
                    })
                }
            }
        }

        listOf("Semua" to 0, "Game" to 1, "Belum Ditambah" to 2).forEach { (label, mode) ->
            filterRow.addView(TextView(ctx).apply {
                text = label
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.accent_orange_end))
                setBackgroundResource(R.drawable.bg_chip_active)
                val d = resources.displayMetrics.density
                setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (6 * d).toInt() }
                setOnClickListener {
                    filterMode = mode
                    renderFiltered(searchInput.text?.toString().orEmpty())
                }
            })
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderFiltered(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        viewLifecycleOwner.lifecycleScope.launch {
            allDetected = withContext(Dispatchers.IO) {
                container.freeFireDetector.scanAllLaunchableApps()
            }
            if (dialog.isShowing) {
                renderFiltered(searchInput.text?.toString().orEmpty())
            }
        }

        dialog.show()
    }

    private fun buildSectionLabel(label: String): TextView {
        val ctx = requireContext()
        val topPad = (10 * resources.displayMetrics.density).toInt()
        val bottomPad = (4 * resources.displayMetrics.density).toInt()
        return TextView(ctx).apply {
            text = label
            setTextColor(ContextCompat.getColor(ctx, R.color.accent_orange_end))
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(4, topPad, 4, bottomPad)
        }
    }

    private fun buildAppRow(app: DetectedAppInfo, onPick: () -> Unit): GlassListRow {
        val ctx = requireContext()
        val status = if (app.installed) {
            getString(R.string.home_picker_installed)
        } else {
            getString(R.string.home_picker_not_installed)
        }
        val margin = (6 * resources.displayMetrics.density).toInt()
        return GlassListRow(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = margin }
            bind(
                title = app.displayName,
                subtitle = app.packageName,
                iconDrawable = app.icon,
                badgeText = status,
                badgeActive = app.installed
            )
            setOnClickListener { onPick() }
        }
    }

    private fun showHowToPlayDialog(profile: GameProfileData) {
        val ctx = requireContext()
        val container = RelicApplication.from(ctx).container
        container.profileRepository.selectActiveProfile(profile.id)

        val dialog = GlassDialog(ctx)
        val dialogView = layoutInflater.inflate(R.layout.dialog_how_to_play, null)
        dialog.setContentView(dialogView)

        dialogView.findViewById<TextView>(R.id.tv_dialog_game_name).text =
            "${getString(R.string.how_to_play_title)} • ${profile.displayName}"
        val tvStatus = dialogView.findViewById<TextView>(R.id.tv_hold_status)
        val ringBtn = dialogView.findViewById<RingProgressButton>(R.id.btn_hold_launch_ring)
        ringBtn.centerLabel = "TAHAN"

        ringBtn.onHoldStateChanged = { holding ->
            tvStatus.text = if (holding) {
                getString(R.string.how_to_play_holding)
            } else {
                getString(R.string.how_to_play_hold_label)
            }
        }
        ringBtn.onHoldCompleted = {
            tvStatus.text = getString(R.string.how_to_play_launching)
            val latestProfile = container.profileRepository.activeProfile.value ?: profile
            viewLifecycleOwner.lifecycleScope.launch {
                homeFeatureController?.markLaunchedAndApplyDnd(latestProfile)
                container.displayOverrideManager.applyProfilePresetForLaunch(latestProfile)
                container.sessionBus.emit(SessionEvent.GameLaunched(latestProfile.packageName))
                RelicForegroundService.startService(ctx, RelicForegroundService.ACTION_ARM_FOR_GAME)
                val launchIntent = container.freeFireDetector.buildLaunchIntent(latestProfile.packageName)
                if (dialog.isShowing) {
                    dialog.dismiss()
                }
                if (launchIntent != null) {
                    startActivity(launchIntent)
                } else {
                    Toast.makeText(ctx, getString(R.string.how_to_play_not_installed), Toast.LENGTH_LONG).show()
                    RelicForegroundService.startService(ctx, RelicForegroundService.ACTION_SHOW_OVERLAY_NOW)
                }
            }
        }

        dialogView.findViewById<Button>(R.id.btn_dialog_cancel).setOnClickListener {
            ringBtn.resetHold()
            dialog.dismiss()
        }
        dialog.show()
    }
}
