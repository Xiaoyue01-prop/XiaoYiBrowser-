package com.example.webedge

import org.junit.After
import org.junit.Before

/** Robolectric recreates Application and its preferences between tests, but may
 * reuse the sandbox classloader. Keep the process singleton scoped to one test. */
abstract class IsolatedStoreTest {
    @Before
    @After
    fun resetStoreForTest() {
        Store::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
    }
}
