package io.github.jasondorjeshort.dystopo.app.share

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T90: peers kept across restarts: what is written, what comes back, and a damaged file. */
class PeerStoreTest {
    @Test
    fun aPeerComesBackAsItWasSavedAndMarkedRestored() {
        val p = PeerSources.Peer("10.0.2.16:8841", "7K3MQW2D9XHPT4CA").apply {
            name = "Dystopo Pixel 6 3f2a"
            device = "3f2a91c0"
            nsdName = "Dystopo Pixel 6 3f2a"
            addedAt = 1_791_900_000_000
            helloAt = 1_791_900_000_100
            lastSeenAt = 1_791_900_050_000
            listedAt = 1_791_900_000_200
            areas = listOf(mapOf("id" to "0123456789abcdef", "bytes" to 1000L))
        }
        assertEquals("connected", p.state)
        val dir = Files.createTempDirectory("peers").toFile()
        val file = File(dir, PeerSources.STORE_FILE)
        val refused = mapOf("7K3MQW2D9XHPT4CA" to listOf("a:10.0.2.16:8841", "d:3f2a91c0")) // T96
        PeerStore.write(file, PeerStore.encode(listOf(p), listOf("7K3MQW2D9XHPT4CA"), mapOf("10.0.2.16:8841" to "10.0.2.2:8842"), refused))
        val back = PeerStore.read(file)!!
        assertEquals(refused, back.refused, "which phone refused which code survives a restart")
        assertTrue(PeerCodes().apply { restore(back.codes, back.refused) }.isRefused(back.peers.single().phone, back.peers.single().code))
        val q = back.peers.single()
        assertEquals(p.addr, q.addr)
        assertEquals(p.code, q.code)
        assertEquals(p.name, q.name)
        assertEquals(p.device, q.device)
        assertEquals(p.nsdName, q.nsdName)
        assertEquals(p.addedAt, q.addedAt)
        assertEquals(p.lastSeenAt, q.lastSeenAt)
        assertEquals(emptyList(), q.areas, "T586: what it has is asked for again")
        assertNull(q.listedAt)
        assertTrue(q.restored)
        assertEquals("saved", q.state, "listed before it answers")
        q.error = "connect timed out"
        assertEquals("unreachable", q.state)
        assertEquals(listOf("7K3MQW2D9XHPT4CA"), back.codes)
        assertEquals(mapOf("10.0.2.16:8841" to "10.0.2.2:8842"), back.via)
        assertTrue(!File(file.parentFile, file.name + ".tmp").exists())
        dir.deleteRecursively()
    }

    @Test
    fun aDamagedFileOrEntryIsSkipped() {
        val dir = Files.createTempDirectory("peers").toFile()
        val file = File(dir, "peers.json")
        assertNull(PeerStore.read(file), "no file: no peers")
        file.writeText("{\"version\": 1, \"peers\": [")
        assertNull(PeerStore.read(file), "a truncated file is ignored")
        // One entry without a valid code and one bad code in the list are dropped; the rest is kept.
        file.writeText(
            """{"version": 1, "codes": ["nope", "7K3M-QW2D-9XHP-T4CA"], "peers": [{"addr": "10.0.2.16:8841", "code": "short"},
              {"addr": "10.0.2.20:8841", "code": "7K3MQW2D9XHPT4CA", "catalog": {"version": 1, "packs": []}, "areas": [{"id": "a1", "name": "Paradise"}]}]}""",
        )
        val back = PeerStore.read(file)!!
        assertEquals(listOf("10.0.2.20:8841"), back.peers.map { it.addr })
        assertEquals(listOf("7K3MQW2D9XHPT4CA"), back.codes)
        assertEquals(emptyMap(), back.refused, "a T90 file has no refusals")
        assertEquals(emptyList(), back.peers.single().areas, "T586: the catalog and areas an older app kept are passed over")
        dir.deleteRecursively()
    }

    @Test
    fun theSeenLineSaysWhereAPeerStands() {
        val now = 1_791_900_000_000
        val p = PeerSources.Peer("10.0.2.16:8841", "7K3MQW2D9XHPT4CA").apply { lastSeenAt = now - 3 * 60_000 }
        assertEquals("Connected, last seen 3 min ago", peerSeenLine(p, now))
        p.restored = true
        assertTrue(peerSeenLine(p, now).startsWith("Saved from before"))
        p.error = "connect timed out"
        p.nextRetryAt = now + 30_000
        assertEquals("Not reachable; trying again in 30 s (last seen 3 min ago)", peerSeenLine(p, now))
        p.error = PeerSources.CODE_CHANGED
        assertEquals("codeChanged", p.state, "a kept code that no longer opens is not retried")
        assertTrue(peerSeenLine(p, now).startsWith("Its code changed"))
        p.restored = false
        assertEquals("codeChanged", p.state, "T96: also for a peer that was connected when its code changed")
        p.stateAt = 1_000
        p.setState(null)
        assertEquals("connected", p.state)
        assertTrue(p.stateAt > 1_000, "a state change is noted")
        val changedAt = p.stateAt
        p.setState(null)
        assertEquals(changedAt, p.stateAt, "no change, no new time")
        assertEquals("just now", ago(1_000))
        assertEquals("2 h ago", ago(2 * 3_600_000L))
    }
}
