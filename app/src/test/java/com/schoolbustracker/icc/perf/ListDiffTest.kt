package com.schoolbustracker.icc.perf

import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListUpdateCallback
import com.schoolbustracker.icc.domain.models.Stop
import com.schoolbustracker.icc.presentation.department.RouteEditFragment
import com.schoolbustracker.icc.presentation.department.Stat
import com.schoolbustracker.icc.presentation.department.StatAdapter
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * RecyclerView work per update: 1.0.0 called notifyDataSetChanged() (every visible row re-bound); 1.0.1 uses
 * ListAdapter + DiffUtil with the adapters' real ItemCallbacks. Counts are rows re-bound / moved per update.
 */
class ListDiffTest {
    private class Counter : ListUpdateCallback {
        var changed = 0; var inserted = 0; var removed = 0; var moved = 0
        override fun onInserted(position: Int, count: Int) { inserted += count }
        override fun onRemoved(position: Int, count: Int) { removed += count }
        override fun onMoved(fromPosition: Int, toPosition: Int) { moved++ }
        override fun onChanged(position: Int, count: Int, payload: Any?) { changed += count }
        val total get() = changed + inserted + removed + moved
    }

    private fun <T> diff(old: List<T>, new: List<T>, cb: DiffUtil.ItemCallback<T>): Counter {
        val c = Counter()
        DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = old.size
            override fun getNewListSize() = new.size
            override fun areItemsTheSame(o: Int, n: Int) = cb.areItemsTheSame(old[o]!!, new[n]!!)
            override fun areContentsTheSame(o: Int, n: Int) = cb.areContentsTheSame(old[o]!!, new[n]!!)
        }).dispatchUpdatesTo(c)
        return c
    }

    private fun stats(online: Int, active: Int) = listOf(
        Stat("Students", "420", 1), Stat("Drivers", "14", 2), Stat("Buses", "12", 3), Stat("Routes", "9", 4),
        Stat("Active trips", "$active", 5), Stat("Buses online", "$online", 6), Stat("Pending", "3", 7), Stat("SOS", "0", 8),
    )

    @Test fun `dashboard tiles re-bind only what changed on live ticks`() {
        // 10 moving buses × one location write every 5 s ≈ 2 ticks/s; 5 minutes = 600 ticks.
        // "Buses online" / "Active trips" change on 4 of them (a bus goes offline / a trip starts).
        val ticks = (0 until 600).map { i -> stats(online = if (i < 150) 10 else if (i < 400) 9 else 10, active = if (i < 300) 10 else if (i < 500) 11 else 10) }
        var before = 0; var after = 0
        val samples = ArrayList<Long>()
        var prev = ticks.first()
        before += prev.size; after += prev.size // first bind is the same for both
        for (t in ticks.drop(1)) {
            before += t.size // notifyDataSetChanged(): all 8 tiles re-bound
            val t0 = System.nanoTime()
            after += diff(prev, t, StatAdapter.DIFF).total
            samples += System.nanoTime() - t0
            prev = t
        }
        PerfStats.record("dashboard tiles, 600 live ticks: rows re-bound before=$before after=$after; DiffUtil cost per tick ${PerfStats.fmt(PerfStats.summarize(samples))}")
        assertEquals(600 * 8, before)
        assertEquals(8 + 4, after)
    }

    @Test fun `route editor reorder moves two rows instead of re-binding all`() {
        val stops = (0 until 30).map { Stop("Stop $it", 18.5 + it * 0.001, 73.85, it) }
        val cb = object : DiffUtil.ItemCallback<RouteEditFragment.StopItem>() {
            override fun areItemsTheSame(a: RouteEditFragment.StopItem, b: RouteEditFragment.StopItem) = a.stop == b.stop
            override fun areContentsTheSame(a: RouteEditFragment.StopItem, b: RouteEditFragment.StopItem) = a == b
        }
        fun items(l: List<Stop>) = l.mapIndexed { i, s -> RouteEditFragment.StopItem(i, s) }
        val moved = stops.toMutableList().also { java.util.Collections.swap(it, 10, 9) }
        val c = diff(items(stops), items(moved), cb)
        val edited = stops.toMutableList().also { it[5] = it[5].copy(name = "Main Gate") }
        val e = diff(items(stops), items(edited), cb)
        PerfStats.record("route editor (30 stops): move-up before=30 rebinds after=${c.total} ops (moved=${c.moved}, changed=${c.changed}); edit one stop before=30 after=${e.total}")
        assertEquals(1, c.moved)
        assertEquals(2, c.changed) // both rows re-numbered
        assertEquals(2, e.total)   // remove + insert of the edited identity
    }
}
