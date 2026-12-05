package com.schoolbustracker.icc.presentation.department

import android.os.Bundle
import androidx.core.os.bundleOf
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.domain.models.Role
import com.schoolbustracker.icc.notifications.DeepLink
import com.schoolbustracker.icc.presentation.common.RoleActivity
import com.schoolbustracker.icc.presentation.trips.TripArgs

class DepartmentActivity : RoleActivity() {
    override val role = Role.DEPARTMENT
    override val graph = R.navigation.nav_department
    override val menu = R.menu.menu_department
    override val topLevel = setOf(R.id.dept_dashboard, R.id.dept_students, R.id.dept_buses, R.id.dept_live, R.id.dept_more)

    override fun handleDeepLink(extras: Bundle) {
        when (DeepLink.targetFor(extras.getString(DeepLink.KEY_TYPE))) {
            DeepLink.Target.SOS -> extras.getString(DeepLink.KEY_ALERT_ID)?.let { open(R.id.sos_detail, bundleOf("alertId" to it)) } ?: open(R.id.dept_sos)
            DeepLink.Target.TRIP -> extras.getString(DeepLink.KEY_TRIP_ID)?.let { open(R.id.trip_detail, TripArgs.detail(it)) } ?: open(R.id.trips)
            DeepLink.Target.REGISTRATIONS -> open(R.id.dept_pending)
            DeepLink.Target.NOTIFICATIONS -> open(R.id.notifications)
            DeepLink.Target.HOME, null -> Unit
        }
    }
}
