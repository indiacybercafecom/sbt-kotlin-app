package com.schoolbustracker.icc.presentation

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.bundleOf
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavOptions
import androidx.navigation.fragment.NavHostFragment
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.databinding.ActivityMainBinding
import com.schoolbustracker.icc.di.appContainer
import com.schoolbustracker.icc.domain.models.AccessState
import com.schoolbustracker.icc.domain.models.Role
import com.schoolbustracker.icc.notifications.DeepLink
import com.schoolbustracker.icc.presentation.department.DepartmentActivity
import com.schoolbustracker.icc.presentation.driver.DriverActivity
import com.schoolbustracker.icc.presentation.student.StudentActivity
import kotlinx.coroutines.launch

/**
 * Splash / session check and the common authentication flow. Routes strictly by [AccessState];
 * role dashboards live in separate activities so an unauthorised role can never see their navigation.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var nav: NavController
    private var pendingDeepLink: Bundle? = null
    private val startedAt = SystemClock.elapsedRealtime()

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        val session = appContainer.session
        splash.setKeepOnScreenCondition {
            session.state.value is AccessState.Loading && SystemClock.elapsedRealtime() - startedAt < 6_000
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        nav = (supportFragmentManager.findFragmentById(R.id.nav_host) as NavHostFragment).navController
        pendingDeepLink = DeepLink.extract(intent)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { appContainer.connectivity.online.collect { binding.offline.root.isVisible = !it } }
                launch { session.state.collect(::route) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        DeepLink.extract(intent)?.let { pendingDeepLink = it }
        (appContainer.session.state.value as? AccessState.Granted)?.let(::openDashboard)
    }

    private fun route(state: AccessState) {
        val current = nav.currentDestination?.id
        when (state) {
            AccessState.Loading -> Unit
            AccessState.SignedOut -> if (current !in setOf(R.id.login, R.id.register, R.id.forgot)) go(R.id.login)
            is AccessState.NeedsProfile -> if (current != R.id.register) go(R.id.register, bundleOf("completeProfile" to true))
            is AccessState.Pending, is AccessState.Restricted, AccessState.UseWebsite, is AccessState.Error -> if (current != R.id.gate) go(R.id.gate)
            is AccessState.Granted -> openDashboard(state)
        }
    }

    private fun go(dest: Int, args: Bundle? = null) {
        nav.navigate(dest, args, NavOptions.Builder().setPopUpTo(R.id.nav_auth, true).build())
    }

    private fun openDashboard(state: AccessState.Granted) {
        val target = when (state.role) {
            Role.DEPARTMENT -> DepartmentActivity::class.java
            Role.DRIVER -> DriverActivity::class.java
            Role.STUDENT -> StudentActivity::class.java
            else -> return
        }
        val i = Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        pendingDeepLink?.let { i.putExtras(it) }
        pendingDeepLink = null
        startActivity(i)
        finish()
    }
}
