package com.labteto.dshmobile.data

import javax.inject.Singleton
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The store that the UI reads must be the store that the connection fills.
 *
 * This is not a stylistic assertion. The scope was lost once, in a merge: `@Singleton` ended up
 * attached to a `const val` instead of the class, so Hilt built a fresh `SessionStore` for every
 * injection. Nothing failed, nothing logged — the drawer simply read an instance that no loader had
 * ever touched and showed "No sessions yet", while another instance held the whole list. The
 * symptom ("it loads after a few minutes") looked like a network problem, and cost a device-debug
 * session to find.
 *
 * A missing scope on an `@Inject` class is silent by design, which is exactly why it gets a test.
 */
class SessionStoreScopeTest {

    @Test
    fun `SessionStore is a process singleton`() {
        assertTrue(
            "SessionStore must be @Singleton: an unscoped one gives the UI a store nothing loads",
            SessionStore::class.java.isAnnotationPresent(Singleton::class.java),
        )
    }
}
