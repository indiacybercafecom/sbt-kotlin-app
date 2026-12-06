package com.schoolbustracker.icc.utils

import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private object None

/**
 * Pairs every value of this flow with the latest value of a dependent flow chosen by [key] — and keeps that dependent
 * subscription alive while the key stays the same.
 *
 * `flatMapLatest { a -> inner(key(a)).map { a to it } }` cancels and re-attaches the inner Firestore listener on
 * every outer emission (e.g. each bus-document change re-subscribed the route listener). Here the inner flow is only
 * re-subscribed when the key changes; other outer changes are combined with the inner value already held.
 * Pairs are emitted only once the inner flow for the current key has produced a value (same as flatMapLatest), and
 * an inner value is never paired with an outer value of a different key. Errors from either side propagate.
 */
fun <A, K, B> Flow<A>.combineLatestByKey(key: (A) -> K, inner: (K) -> Flow<B>): Flow<Pair<A, B>> = channelFlow {
    val lock = Mutex()
    var currentKey: Any? = None
    var latestOuter: Any? = None
    var latestInner: Any? = None
    var innerJob: Job? = null

    suspend fun ProducerScope<Pair<A, B>>.emitIfReady() {
        @Suppress("UNCHECKED_CAST")
        if (latestOuter !== None && latestInner !== None) send(latestOuter as A to latestInner as B)
    }

    collect { a ->
        val k = key(a)
        val restart = lock.withLock {
            latestOuter = a
            if (k != currentKey) { currentKey = k; latestInner = None; true } else { emitIfReady(); false }
        }
        if (restart) {
            innerJob?.cancel()
            innerJob = launch {
                inner(k).collect { b -> lock.withLock { if (currentKey == k) { latestInner = b; emitIfReady() } } }
            }
        }
    }
}
