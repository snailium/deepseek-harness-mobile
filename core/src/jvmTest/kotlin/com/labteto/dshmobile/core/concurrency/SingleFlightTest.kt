package com.labteto.dshmobile.core.concurrency

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The guarantee a renewal needs: one mint at a time per host, and the losers read what it produced.
 *
 * `dsh-mobile` refuses a second concurrent renewal of the same device with **429**, and a 429 on that
 * path is indistinguishable from "this phone is not paired" — so overlapping renewals turn a slow
 * start into a failed one. This pins the two halves of the fix: calls never overlap, and a waiter
 * that re-checks inside the lock does not ask again.
 */
class SingleFlightTest {

    @Test
    fun `two calls on one key never overlap`() = runBlocking {
        val flight = SingleFlight<String>()
        val inside = AtomicInteger()
        val maxInside = AtomicInteger()

        (1..8).map {
            async(Dispatchers.Default) {
                flight.run("host-a") {
                    maxInside.updateAndGet { max -> maxOf(max, inside.incrementAndGet()) }
                    Thread.sleep(5)
                    inside.decrementAndGet()
                }
            }
        }.awaitAll()

        assertEquals("only one holder at a time", 1, maxInside.get())
    }

    @Test
    fun `a waiter reads what the winner minted instead of minting again`() = runBlocking {
        val flight = SingleFlight<String>()
        val mints = AtomicInteger()
        val held = java.util.concurrent.atomic.AtomicReference<String?>(null)

        (1..6).map {
            async(Dispatchers.Default) {
                flight.run("host-a") {
                    // The shape every caller of this uses: look first, mint only if nothing fresh.
                    held.get() ?: "minted-${mints.incrementAndGet()}".also {
                        held.set(it)
                        Thread.sleep(5)
                    }
                }
            }
        }.awaitAll()

        assertEquals("one mint, six readers", 1, mints.get())
    }

    @Test
    fun `different keys do not wait for each other`() = runBlocking {
        val flight = SingleFlight<String>()
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())

        val slow = async(Dispatchers.Default) {
            flight.run("host-a") { Thread.sleep(40); order += "a" }
        }
        val fast = async(Dispatchers.Default) {
            flight.run("host-b") { order += "b" }
        }
        listOf(slow, fast).awaitAll()

        // b finished while a was still sleeping: the lock is per key, not global.
        assertEquals(listOf("b", "a"), order.toList())
        assertEquals(2, flight.tracked)
    }
}
