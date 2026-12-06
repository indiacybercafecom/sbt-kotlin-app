package com.schoolbustracker.icc.presentation.common

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.MenuRes
import androidx.annotation.NavigationRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.AppBarConfiguration
import androidx.navigation.ui.setupWithNavController
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.databinding.ActivityRoleBinding
import com.schoolbustracker.icc.di.appContainer
import com.schoolbustracker.icc.domain.models.AccessState
import com.schoolbustracker.icc.domain.models.Role
import com.schoolbustracker.icc.notifications.DeepLink
import com.schoolbustracker.icc.presentation.MainActivity
import kotlinx.coroutines.launch

/**
 * Shared shell for the three dashboards: toolbar, offline banner, role-specific bottom navigation and a live
 * access guard. If the user's role, status or institution changes (e.g. on the Main Admin website) the activity
 * immediately hands back to [MainActivity], which re-routes — a role never keeps another role's screens.
 */
abstract class RoleActivity : AppCompatActivity() {
    protected abstract val role: Role
    @get:NavigationRes protected abstract val graph: Int
    @get:MenuRes protected abstract val menu: Int
    /** Destinations that show the bottom bar (and no Up arrow). */
    protected abstract val topLevel: Set<Int>

    protected lateinit var binding: ActivityRoleBinding
    protected lateinit var nav: NavController

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val current = appContainer.session.state.value
        if (current !is AccessState.Granted || current.role != role) { leave(); return }

        binding = ActivityRoleBinding.inflate(layoutInflater)
        setContentView(binding.root)
        val host = supportFragmentManager.findFragmentById(R.id.nav_host) as NavHostFragment
        nav = host.navController
        nav.setGraph(graph)
        binding.bottomNav.inflateMenu(menu)
        binding.bottomNav.setupWithNavController(nav)
        binding.toolbar.setupWithNavController(nav, AppBarConfiguration(topLevel))
        nav.addOnDestinationChangedListener { _, dest, _ -> binding.bottomNav.isVisible = dest.id in topLevel }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { appContainer.connectivity.online.collect { binding.offline.root.isVisible = !it } }
                launch {
                    appContainer.session.state.collect { st ->
                        when {
                            st is AccessState.Loading -> Unit
                            st is AccessState.Granted && st.role == role -> Unit
                            else -> leave()
                        }
                    }
                }
            }
        }
        if (savedInstanceState == null) {
            askNotificationPermissionOnce()
            DeepLink.extract(intent)?.let { binding.root.post { handleDeepLink(it) } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::nav.isInitialized) DeepLink.extract(intent)?.let { handleDeepLink(it) }
    }

    override fun onResume() {
        super.onResume()
        appContainer.session.onForeground()
    }

    /** Opens the screen a notification points to. */
    protected abstract fun handleDeepLink(extras: Bundle)

    private fun leave() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
    }

    private fun askNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < 33) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("sbt_ui", MODE_PRIVATE)
        if (prefs.getBoolean("asked_notifications", false)) return
        prefs.edit { putBoolean("asked_notifications", true) }
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun setScreenTitle(text: CharSequence) { if (::binding.isInitialized) binding.toolbar.title = text }

    /** Full-screen destinations (the stop picker) hide the toolbar while they are shown. */
    fun setToolbarVisible(visible: Boolean) { if (::binding.isInitialized) binding.toolbar.isVisible = visible }

    /** Navigates to [dest] unless it is already showing. */
    fun open(dest: Int, args: Bundle? = null) {
        if (nav.currentDestination?.id == dest && args == null) return
        runCatching { nav.navigate(dest, args) }
    }
}

fun androidx.fragment.app.Fragment.screenTitle(text: CharSequence) { (activity as? RoleActivity)?.setScreenTitle(text) }
