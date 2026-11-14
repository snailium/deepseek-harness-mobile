package com.labteto.dshmobile.core.concurrency

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One at a time per key, and the waiters share the winner's effect.
 *
 * Written for a credential that can only be minted once: `dsh-mobile` answers **429** for a second
 * renewal of the same device while the first is still in flight (`inFlight.has(deviceId)` in its
 * renewal handler). Two callers racing to renew therefore do not both get a session — one gets a
 * session and the other gets a throttle it cannot tell apart from being paired with nothing.
 * Serialising is the fix; the *re-check inside the lock* is what makes it cheap, because a caller
 * that waited then reads the value the winner published instead of asking again.
 *
 * So [run] only guarantees mutual exclusion. The dedupe happens in the block, which is expected to
 * look for the fresh value before doing the expensive thing:
 *
 * ```
 * singleFlight.run(hostId) {
 *     current()?.takeIf { it !== stale && it.isLive() } ?: mint()
 * }
 * ```
 *
 * Entries are kept for the life of the object. That is deliberate rather than an oversight: the keys
 * are host ids, of which a device has a handful, and evicting a mutex while another caller is queued
 * on it would let a third caller run beside them — the exact overlap this exists to prevent.
 */
class SingleFlight<K : Any> {

    private val locks = HashMap<K, Mutex>()

    /** Run [block] with no other [key] holder inside, waiting for whoever got there first. */
    suspend fun <V> run(key: K, block: suspend () -> V): V =
        synchronized(locks) { locks.getOrPut(key) { Mutex() } }.withLock { block() }

    /** How many keys are currently tracked. For tests, and for spotting a leak in a heap dump. */
    val tracked: Int get() = synchronized(locks) { locks.size }
}
