package com.schoolbustracker.icc.perf

import com.schoolbustracker.icc.domain.TestData
import com.schoolbustracker.icc.domain.models.Bus
import com.schoolbustracker.icc.utils.combineLatestByKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * Student / driver assignment flows: bus document updates vs. route-listener attachments.
 * "Before" is the 1.0.0 operator (flatMapLatest per bus update); "after" is [combineLatestByKey].
 * The route source is an in-memory stand-in for a Firestore document listener that counts attach / detach.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RouteListenerChurnTest {
    private class CountingRouteSource {
        val attached = AtomicInteger()
        val detached = AtomicInteger()
        fun observe(routeId: String?): Flow<String?> = flow {
            attached.incrementAndGet()
            emit(routeId?.let { "route:$it" })
            awaitCancellation()
        }.onCompletion { detached.incrementAndGet() }
    }

    /** 120 bus-doc updates (driver / status / updated_at changes); the route id changes once, at update 60. */
    private fun busUpdates(): List<Bus> = (0 until 120).map { i ->
        TestData.bus().copy(routeId = if (i < 60) "r1" else "r2", updatedAt = i.toLong(), status = if (i % 7 == 0) "maintenance" else "active")
    }

    private fun before(src: CountingRouteSource, outer: Flow<Bus>) = outer.flatMapLatest { bus -> src.observe(bus.routeId).map { bus to it } }
    private fun after(src: CountingRouteSource, outer: Flow<Bus>) = outer.combineLatestByKey({ it.routeId }) { src.observe(it) }

    private fun outerFlow(list: List<Bus>) = flow { list.forEach { emit(it); yield() } }

    @Test fun `route listener attaches once per route id instead of once per bus update`() = runTest {
        val updates = busUpdates()
        val results = mutableMapOf<String, Pair<Int, Int>>()
        for ((name, op) in listOf<Pair<String, (CountingRouteSource, Flow<Bus>) -> Flow<Pair<Bus, String?>>>>("before" to ::before, "after" to ::after)) {
            val src = CountingRouteSource()
            val seen = mutableListOf<Pair<Bus, String?>>()
            val job = launch { op(src, outerFlow(updates)).collect { seen += it } }
            advanceUntilIdle()
            job.cancel()
            advanceUntilIdle()
            // Every delivered pair is consistent: the route belongs to that bus's route id.
            assertTrue(seen.all { (bus, route) -> route == "route:${bus.routeId}" })
            assertEquals(updates.last(), seen.last().first)
            results[name] = src.attached.get() to seen.size
        }
        PerfStats.record("route-listener attachments for 120 bus updates (1 route change): before=${results["before"]!!.first} after=${results["after"]!!.first}; downstream emissions before=${results["before"]!!.second} after=${results["after"]!!.second}")
        assertEquals(120, results["before"]!!.first)
        assertEquals(2, results["after"]!!.first)
        assertEquals(120, results["after"]!!.second)
    }

    /** Per-update latency (outer emit → downstream receipt) on Dispatchers.Default, 500 warm-up + 3000 measured. */
    @Test fun `per update latency p50 p95`() = runBlocking(Dispatchers.Default) {
        val lines = mutableListOf<String>()
        for ((name, op) in listOf<Pair<String, (CountingRouteSource, Flow<Bus>) -> Flow<Pair<Bus, String?>>>>("before" to ::before, "after" to ::after)) {
            val src = CountingRouteSource()
            val input = Channel<Bus>(Channel.RENDEZVOUS)
            var waiter = CompletableDeferred<Unit>()
            val job = launch { op(src, input.consumeAsFlow()).collect { waiter.complete(Unit) } }
            val samples = ArrayList<Long>()
            val base = TestData.bus()
            for (i in 0 until 3_500) {
                waiter = CompletableDeferred()
                val t0 = System.nanoTime()
                input.send(base.copy(updatedAt = i.toLong()))
                waiter.await()
                if (i >= 500) samples += System.nanoTime() - t0
            }
            job.cancel()
            val s = PerfStats.summarize(samples)
            lines += "$name: ${PerfStats.fmt(s)} attachments=${src.attached.get()}"
            if (name == "after") assertEquals(1, src.attached.get())
        }
        PerfStats.record("bus update → assignment latency (in-memory listener, JVM): " + lines.joinToString(" | "))
    }

    @Test fun `inner value is never paired with an outer value of another key`() = runTest {
        val src = CountingRouteSource()
        val seen = mutableListOf<Pair<Bus, String?>>()
        val job = launch { after(src, outerFlow(busUpdates() + TestData.bus().copy(routeId = null))).collect { seen += it } }
        advanceUntilIdle(); job.cancel(); advanceUntilIdle()
        assertTrue(seen.all { (bus, route) -> route == bus.routeId?.let { "route:$it" } })
        assertEquals(null, seen.last().second)
        assertEquals(3, src.attached.get())
        assertEquals(3, src.detached.get())
    }

    @Test fun `errors from the inner flow propagate`() = runTest {
        val failing: (String?) -> Flow<String?> = { flow { throw IllegalStateException("denied") } }
        val r = runCatching { outerFlow(busUpdates()).combineLatestByKey({ it.routeId }, failing).collect { } }
        assertTrue(r.exceptionOrNull() is IllegalStateException)
    }
}
