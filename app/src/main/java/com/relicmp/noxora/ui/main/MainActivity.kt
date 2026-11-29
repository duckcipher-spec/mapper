package com.relicmp.noxora.ui.main

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.relicmp.noxora.R
import com.relicmp.noxora.RelicApplication
import com.relicmp.noxora.databinding.ActivityMainBinding
import com.relicmp.noxora.ui.components.FloatingNavRail
import com.relicmp.noxora.ui.components.MotionSpring
import com.relicmp.noxora.ui.home.HomeFragment
import com.relicmp.noxora.ui.permissions.PermissionsFragment
import com.relicmp.noxora.ui.settings.SettingsFragment
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val basePad = (16 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(binding.mainContentRow) { view, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.updatePadding(
                left = basePad + sys.left,
                top = basePad + sys.top,
                right = basePad + sys.right,
                bottom = basePad + sys.bottom
            )
            insets
        }

        binding.floatingNavRail.onDestinationSelected = { destination ->
            navigateTo(destination)
        }
        observeBatterySaver()

        if (savedInstanceState == null) {
            binding.floatingNavRail.selectDestination(FloatingNavRail.Destination.HOME, notify = false)
            navigateTo(FloatingNavRail.Destination.HOME)
        }
    }

    private fun navigateTo(destination: FloatingNavRail.Destination) {
        val fragment: Fragment = when (destination) {
            FloatingNavRail.Destination.HOME -> HomeFragment()
            FloatingNavRail.Destination.PERMISSIONS -> PermissionsFragment()
            FloatingNavRail.Destination.SETTINGS -> SettingsFragment()
        }
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, fragment)
            .commit()

        binding.fragmentContainer.alpha = 0f
        binding.fragmentContainer.translationX = 18f
        MotionSpring.alphaTo(binding.fragmentContainer, 1f)
        MotionSpring.translateXTo(binding.fragmentContainer, 0f)
    }

    private fun observeBatterySaver() {
        val repo = RelicApplication.from(this).container.profileRepository
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                repo.overlayConfig.collectLatest { cfg ->
                    binding.ambientBackdrop.setBatterySaverEnabled(cfg.batterySaverEnabled)
                }
            }
        }
    }
}
