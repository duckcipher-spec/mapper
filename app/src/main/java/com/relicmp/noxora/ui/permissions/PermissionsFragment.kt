package com.relicmp.noxora.ui.permissions

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.relicmp.noxora.R
import com.relicmp.noxora.RelicApplication
import com.relicmp.noxora.core.service.RelicForegroundService
import com.relicmp.noxora.databinding.FragmentPermissionsBinding
import com.relicmp.noxora.databinding.ItemPermissionCardBinding
import com.relicmp.noxora.domain.permission.PermissionSnapshot
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class PermissionsFragment : Fragment() {

    private var _binding: FragmentPermissionsBinding? = null
    private val binding get() = requireNotNull(_binding)

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            RelicForegroundService.startService(requireContext(), RelicForegroundService.ACTION_START)
        }
        refreshPermissionsUi()
    }

    private val safTreeLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { requireContext().contentResolver.takePersistableUriPermission(uri, flags) }
            RelicApplication.from(requireContext()).container.profileRepository.setStorageTreeUri(uri.toString())
        }
        refreshPermissionsUi()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentPermissionsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                RelicForegroundService.isRunning.collectLatest {
                    refreshPermissionsUi()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionsUi()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    private fun refreshPermissionsUi() {
        val ctx = context ?: return
        val container = RelicApplication.from(ctx).container
        val snap = container.permissionManager.snapshot()
        renderSnapshot(snap)
    }

    private fun renderSnapshot(snap: PermissionSnapshot) {
        val ctx = requireContext()
        val pm = RelicApplication.from(ctx).container.permissionManager

        binding.ringPermTotal.setProgress(snap.activeCount.toFloat() / snap.totalCount.toFloat())
        binding.tvPermSummary.text = "${snap.activeCount}/${snap.totalCount} ${getString(R.string.perm_status_active)}"
        binding.containerPermissionCards.removeAllViews()

        addPermissionCard(
            iconRes = R.drawable.ic_storage,
            title = getString(R.string.perm_storage_title),
            desc = getString(R.string.perm_storage_desc),
            granted = snap.storageGranted,
            primaryLabel = getString(R.string.perm_grant),
            onPrimary = { safTreeLauncher.launch(null) },
            secondaryLabel = "All Files",
            onSecondary = { runCatching { startActivity(pm.buildAllFilesStorageIntent()) } }
        )

        addPermissionCard(
            iconRes = R.drawable.ic_layers,
            title = getString(R.string.perm_overlay_title),
            desc = getString(R.string.perm_overlay_desc),
            granted = snap.overlayGranted,
            primaryLabel = getString(R.string.perm_grant),
            onPrimary = { runCatching { startActivity(pm.buildOverlaySettingsIntent()) } }
        )

        addPermissionCard(
            iconRes = R.drawable.ic_battery,
            title = getString(R.string.perm_battery_title),
            desc = getString(R.string.perm_battery_desc),
            granted = snap.batteryGranted,
            primaryLabel = getString(R.string.perm_grant),
            onPrimary = { runCatching { startActivity(pm.buildBatteryExemptionIntent()) } },
            secondaryLabel = getString(R.string.perm_battery_oem),
            onSecondary = { runCatching { startActivity(pm.resolveOemBatteryIntent()) } }
        )

        val notifReady = snap.notificationGranted && snap.persistentServiceRunning
        addPermissionCard(
            iconRes = R.drawable.ic_bell,
            title = getString(R.string.perm_notif_title),
            desc = getString(R.string.perm_notif_desc),
            granted = notifReady,
            primaryLabel = if (notifReady) getString(R.string.notif_action_exit) else getString(R.string.perm_grant),
            onPrimary = {
                if (notifReady) {
                    RelicForegroundService.exitAll(ctx)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !snap.notificationGranted) {
                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    RelicForegroundService.startService(ctx, RelicForegroundService.ACTION_START)
                }
            }
        )

        addPermissionCard(
            iconRes = R.drawable.ic_nav_shield,
            title = getString(R.string.perm_foreground_title),
            desc = getString(R.string.perm_foreground_desc),
            granted = snap.foregroundDetectorGranted,
            primaryLabel = getString(R.string.perm_manage),
            onPrimary = { runCatching { startActivity(pm.buildAccessibilityIntent()) } }
        )
    }

    private fun addPermissionCard(
        iconRes: Int,
        title: String,
        desc: String,
        granted: Boolean,
        primaryLabel: String,
        onPrimary: () -> Unit,
        secondaryLabel: String? = null,
        onSecondary: (() -> Unit)? = null
    ) {
        val card = ItemPermissionCardBinding.inflate(layoutInflater, binding.containerPermissionCards, false)
        card.ivPermIcon.setImageResource(iconRes)
        card.ringItemStatus.setProgress(if (granted) 1f else 0.14f)
        card.tvPermTitle.text = title
        card.tvPermDesc.text = desc
        card.tvPermBadge.text = if (granted) {
            getString(R.string.perm_status_active)
        } else {
            getString(R.string.perm_status_pending)
        }
        card.tvPermBadge.background = ContextCompat.getDrawable(
            requireContext(),
            if (granted) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive
        )
        card.tvPermBadge.setTextColor(
            ContextCompat.getColor(
                requireContext(),
                if (granted) R.color.accent_orange_end else R.color.text_secondary
            )
        )
        card.btnPermAction.text = primaryLabel
        card.btnPermAction.setOnClickListener { onPrimary() }

        if (secondaryLabel != null && onSecondary != null) {
            card.btnPermSecondary.visibility = View.VISIBLE
            card.btnPermSecondary.text = secondaryLabel
            card.btnPermSecondary.setOnClickListener { onSecondary() }
        } else {
            card.btnPermSecondary.visibility = View.GONE
        }
        binding.containerPermissionCards.addView(card.root)
    }
}
