package io.github.jasondorjeshort.dystopo.app

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T440: an `object`'s Compose state made on another thread while a composition's snapshot is open must be readable in
 * that snapshot (finding 2026-12-02-updater-state-read-before-it-exists-crashes-a-cold-start). The composition is
 * stood in for by a mutable snapshot taken before the state is made; "another thread" by a thread outside any snapshot.
 */
class ObjectStateTest {
    private fun <T> madeOnAnotherThread(make: () -> T): T {
        var made: T? = null
        thread { made = make() }.join()
        @Suppress("UNCHECKED_CAST")
        return made as T
    }

    @Test
    fun aPlainStateMadeAfterTheSnapshotThrowsThere() {
        // The crash itself: what Compose does with a plain mutableStateOf; if this ever stops throwing, Compose fixed it.
        val composition = Snapshot.takeMutableSnapshot()
        try {
            val state: MutableState<Boolean> = madeOnAnotherThread { mutableStateOf(false) }
            val e = assertFailsWith<IllegalStateException> { composition.enter { state.value } }
            assertTrue("created after the snapshot" in (e.message ?: ""), e.message)
        } finally {
            composition.dispose()
        }
    }

    @Test
    fun anObjectStateMadeAfterTheSnapshotReadsThere() {
        val composition = Snapshot.takeMutableSnapshot()
        try {
            val flag = madeOnAnotherThread { objectStateOf(false) }
            val count = madeOnAnotherThread { objectIntStateOf(3) }
            val map = madeOnAnotherThread { objectStateMapOf<String, Int>().also { it["a"] = 1 } }
            composition.enter {
                assertFalse(flag.value)
                assertEquals(3, count.intValue)
                // Written outside the snapshot after it was taken: not seen there, but no throw either.
                assertTrue(map.isEmpty() || map["a"] == 1)
            }
            composition.apply().check()
        } finally {
            composition.dispose()
        }
        // The next composition (a snapshot taken after the state was made) reads and writes it as usual.
        val flag = madeOnAnotherThread { objectStateOf(false) }
        val next = Snapshot.takeMutableSnapshot()
        try {
            next.enter { flag.value = true }
            next.apply().check()
            assertTrue(flag.value)
        } finally {
            next.dispose()
        }
    }

    @Test
    fun anObjectStateMadeInsideACompositionAndInsideAReadOnlySnapshotWorks() {
        val composition = Snapshot.takeMutableSnapshot()
        val inComposition = composition.enter { objectStateOf(1) }
        composition.apply().check()
        composition.dispose()
        assertEquals(1, inComposition.value)
        val readOnly = Snapshot.takeSnapshot()
        try {
            val inReadOnly = readOnly.enter { objectStateOf(2) }
            assertEquals(2, inReadOnly.value)
            readOnly.enter { assertEquals(2, inReadOnly.value) }
        } finally {
            readOnly.dispose()
        }
    }
}
