package com.schoolbustracker.icc.presentation.department

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.schoolbustracker.icc.R
import com.schoolbustracker.icc.databinding.FragmentDashboardBinding
import com.schoolbustracker.icc.databinding.FragmentListBinding
import com.schoolbustracker.icc.databinding.ItemStatBinding
import com.schoolbustracker.icc.presentation.common.Formatters
import com.schoolbustracker.icc.presentation.common.ListScreen
import com.schoolbustracker.icc.presentation.common.Row
import com.schoolbustracker.icc.presentation.common.RowAdapter
import com.schoolbustracker.icc.presentation.common.collectWhileStarted
import com.schoolbustracker.icc.presentation.common.granted
import com.schoolbustracker.icc.presentation.trips.TripArgs
import com.schoolbustracker.icc.utils.UiState
import kotlinx.coroutines.flow.combine

data class Stat(val label: String, val value: String, val dest: Int)

/**
 * Dashboard tiles. A ListAdapter: the dashboard re-renders on every live location tick (every ~5 s per moving bus),
 * and only tiles whose value changed are re-bound (it used to notifyDataSetChanged() all eight).
 */
class StatAdapter(private val onClick: (Stat) -> Unit) : ListAdapter<Stat, StatAdapter.VH>(DIFF) {
    var items: List<Stat>
        get() = currentList
        set(v) { submitList(v) }

    class VH(val b: ItemStatBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = VH(ItemStatBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    override fun onBindViewHolder(h: VH, position: Int) {
        val s = getItem(position)
        h.b.statValue.text = s.value
        h.b.statLabel.text = s.label
        h.b.root.contentDescription = "${s.label}: ${s.value}"
        h.b.root.setOnClickListener { onClick(s) }
    }

    companion object {
        val DIFF = object : DiffUtil.ItemCallback<Stat>() {
            override fun areItemsTheSame(a: Stat, b: Stat) = a.dest == b.dest
            override fun areContentsTheSame(a: Stat, b: Stat) = a == b
        }
    }
}

/** Department overview: live counts from Firestore / RTDB, SOS needing attention, recent activity. */
class DashboardFragment : Fragment() {
    private var _b: FragmentDashboardBinding? = null
    private val b get() = _b!!
    private val data by departmentData()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentDashboardBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        granted?.institution?.let {
            b.institutionName.text = it.name
            b.institutionType.text = listOfNotNull(it.typeLabel, it.city).joinToString(" · ")
        }
        val stats = StatAdapter { findNavController().navigate(it.dest) }
        b.stats.layoutManager = GridLayoutManager(requireContext(), 2)
        b.stats.adapter = stats
        val activity = RowAdapter { row ->
            when (val k = row.key) {
                is String -> findNavController().navigate(R.id.trip_detail, TripArgs.detail(k))
                is com.schoolbustracker.icc.domain.models.SosAlert -> findNavController().navigate(R.id.sos_detail, Bundle().apply { putString("alertId", k.id) })
            }
        }
        b.activity.layoutManager = LinearLayoutManager(requireContext())
        b.activity.adapter = activity
        b.sosCard.setOnClickListener { findNavController().navigate(R.id.dept_sos) }

        val counts = combine(data.students, data.drivers, data.buses, data.routes, data.pending) { s, d, bu, r, p -> listOf(s, d, bu, r, p) }
        val live = combine(data.activeTrips, data.busLocations, data.sos, data.completedTrips) { a, l, so, c -> listOf(a, l, so, c) }
        collectWhileStarted(combine(counts, live) { a, b2 -> a to b2 }) { (cs, ls) ->
            fun count(ui: UiState<*>): String = when (ui) {
                is UiState.Success -> when (val d = ui.data) { is Collection<*> -> d.size.toString(); else -> "0" }
                is UiState.Error -> "!"
                UiState.Loading -> "…"
            }
            val now = System.currentTimeMillis()
            @Suppress("UNCHECKED_CAST")
            val locs = (ls[1] as? UiState.Success<Map<String, com.schoolbustracker.icc.domain.models.BusLocation>>)?.data
            @Suppress("UNCHECKED_CAST")
            val sosList = (ls[2] as? UiState.Success<List<com.schoolbustracker.icc.domain.models.SosAlert>>)?.data
            val openSos = sosList?.filter(Dept::isOpenSos).orEmpty()
            stats.items = listOf(
                Stat(getString(R.string.stat_students), count(cs[0]), R.id.dept_students),
                Stat(getString(R.string.stat_drivers), count(cs[1]), R.id.dept_drivers),
                Stat(getString(R.string.stat_buses), count(cs[2]), R.id.dept_buses),
                Stat(getString(R.string.stat_routes), count(cs[3]), R.id.dept_routes),
                Stat(getString(R.string.stat_active_trips), count(ls[0]), R.id.trips),
                Stat(getString(R.string.stat_buses_online), locs?.values?.count { Dept.busLive(it, now) }?.toString() ?: count(ls[1]), R.id.dept_live),
                Stat(getString(R.string.stat_pending), count(cs[4]), R.id.dept_pending),
                Stat(getString(R.string.stat_sos), sosList?.let { openSos.size.toString() } ?: count(ls[2]), R.id.dept_sos),
            )
            b.sosCard.isVisible = openSos.isNotEmpty()
            b.sosText.text = getString(R.string.sos_attention, openSos.size)

            val failed = (cs + ls).count { it is UiState.Error }
            b.partial.isVisible = failed > 0
            val firstError = (cs + ls).firstNotNullOfOrNull { (it as? UiState.Error)?.cause }
            if (firstError != null) b.partial.text = getString(R.string.partial_data, com.schoolbustracker.icc.utils.ErrorMessages.of(requireContext(), firstError))

            // Recent activity: latest trip starts / completions and SOS alerts.
            @Suppress("UNCHECKED_CAST")
            val active = (ls[0] as? UiState.Success<List<com.schoolbustracker.icc.domain.models.Trip>>)?.data.orEmpty()
            @Suppress("UNCHECKED_CAST")
            val done = (ls[3] as? UiState.Success<List<com.schoolbustracker.icc.domain.models.Trip>>)?.data.orEmpty()
            val ctx = requireContext()
            val events = buildList {
                active.forEach { t -> add((t.startTime ?: 0L) to Row("a:${t.id}", getString(R.string.activity_trip_started, t.driverName ?: t.busNumber ?: ""), listOfNotNull(t.busNumber, t.routeName).joinToString(" · "), Formatters.dateTime(ctx, t.startTime), Formatters.tripStatus(ctx, t.status), Formatters.statusColor(ctx, "active"), R.drawable.ic_play, key = t.id)) }
                done.take(10).forEach { t -> add((t.endTime ?: t.startTime ?: 0L) to Row("c:${t.id}", getString(R.string.activity_trip_completed, t.driverName ?: t.busNumber ?: ""), listOfNotNull(t.busNumber, t.routeName).joinToString(" · "), Formatters.dateTime(ctx, t.endTime ?: t.startTime), Formatters.tripStatus(ctx, t.status), Formatters.statusColor(ctx, "completed"), R.drawable.ic_check, key = t.id)) }
                sosList.orEmpty().take(10).forEach { a -> add((a.createdAt ?: 0L) to Row("s:${a.id}", getString(R.string.activity_sos, a.driverName ?: getString(R.string.label_driver)), a.message, Formatters.dateTime(ctx, a.createdAt), Formatters.statusLabel(a.status), Formatters.statusColor(ctx, if (a.status == "active") "sos" else a.status), R.drawable.ic_sos, key = a)) }
            }.sortedByDescending { it.first }.take(12).map { it.second }
            activity.submitList(events)
            b.activityEmpty.isVisible = events.isEmpty()
        }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}

/** "More" tab: the remaining Department destinations. */
class MoreFragment : Fragment() {
    private var _b: FragmentListBinding? = null
    private val b get() = _b!!
    private val data by departmentData()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _b = FragmentListBinding.inflate(inflater, container, false); return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val screen = ListScreen(b) { row -> (row.key as? Int)?.let { findNavController().navigate(it) } }
        collectWhileStarted(combine(data.pending, data.sos) { p, s -> p.dataOrNull?.size to s.dataOrNull?.count(Dept::isOpenSos) }) { (pending, sos) ->
            val rows = listOf(
                Row("drivers", getString(R.string.nav_drivers), icon = R.drawable.ic_person, key = R.id.dept_drivers),
                Row("routes", getString(R.string.nav_routes), icon = R.drawable.ic_route, key = R.id.dept_routes),
                Row("trips", getString(R.string.nav_trips), icon = R.drawable.ic_history, key = R.id.trips),
                Row("pending", getString(R.string.nav_pending), icon = R.drawable.ic_pending, status = pending?.takeIf { it > 0 }?.toString(), statusColor = requireContext().getColor(R.color.sbt_warning), key = R.id.dept_pending),
                Row("sos", getString(R.string.nav_sos), icon = R.drawable.ic_sos, status = sos?.takeIf { it > 0 }?.toString(), statusColor = requireContext().getColor(R.color.sbt_danger), key = R.id.dept_sos),
                Row("send", getString(R.string.nav_send_notification), icon = R.drawable.ic_send, key = R.id.send_notification),
                Row("notifications", getString(R.string.nav_notifications), icon = R.drawable.ic_notifications, key = R.id.notifications),
                Row("profile", getString(R.string.nav_profile), icon = R.drawable.ic_person, key = R.id.profile),
            )
            screen.render(UiState.Success(rows), "")
        }
    }

    override fun onDestroyView() { super.onDestroyView(); _b = null }
}
