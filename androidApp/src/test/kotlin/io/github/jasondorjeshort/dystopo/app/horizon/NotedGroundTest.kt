package io.github.jasondorjeshort.dystopo.app.horizon

import androidx.compose.runtime.snapshots.Snapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T534: a composition that read the ground (the height control's line) is told when a sweep notes it. */
class NotedGroundTest {
    private val posted = ArrayList<() -> Unit>()
    private val ground = NotedGround { posted += it }
    private val lat = 46.85
    private val lon = -121.76

    /** Runs what was posted; the states it changed. */
    private fun changed(): Set<Any> {
        val out = HashSet<Any>()
        val handle = Snapshot.registerApplyObserver { states, _ -> out.addAll(states) }
        try {
            posted.toList().also { posted.clear() }.forEach { Snapshot.withMutableSnapshot(it) }
        } finally {
            handle.dispose()
        }
        return out
    }

    @Test
    fun aReaderIsToldWhenTheGroundLands() {
        val read = HashSet<Any>()
        assertNull(Snapshot.observe(readObserver = { read += it }) { ground.at(lat, lon, 100.0) })
        ground.note(lat, lon, 4392.0)
        assertEquals(4392.0, ground.at(lat, lon, 100.0), "readable at once, before the reader is told")
        assertTrue(changed().any { it in read }, "the first reader found no ground and must be drawn again")
    }

    @Test
    fun theSameGroundNotedEachFrameTellsNobody() {
        ground.note(lat, lon, 4392.0)
        assertTrue(changed().isNotEmpty())
        repeat(5) { ground.note(lat, lon, 4392.0) }
        assertTrue(posted.isEmpty())
        ground.note(lat, lon, 4391.0)
        assertFalse(posted.isEmpty())
    }

    @Test
    fun theGroundOfAnotherPlaceIsNotThisOnes() {
        ground.note(lat, lon, 4392.0)
        assertNull(ground.at(lat + 0.01, lon, 100.0))
    }

    @Test
    fun aChosenPlaceNeverStandsOnTheGroundAtThePhone() {
        val phone = 46.81 to -121.77
        ground.note(phone.first, phone.second, 2059.0)
        assertNull(ground.under(lat to lon, phone, 100.0), "none read at the chosen place yet")
        assertEquals(2059.0, ground.under(null, phone, 100.0), "at the fix, the fix's")
        ground.note(lat, lon, 4392.0)
        assertEquals(4392.0, ground.under(lat to lon, phone, 100.0))
        assertNull(ground.under(null, null, 100.0))
    }
}
