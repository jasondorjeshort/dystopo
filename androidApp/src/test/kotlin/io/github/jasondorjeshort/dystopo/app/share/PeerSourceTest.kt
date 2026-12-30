package io.github.jasondorjeshort.dystopo.app.share

import io.github.jasondorjeshort.dystopo.app.Request
import io.github.jasondorjeshort.dystopo.app.Response
import io.github.jasondorjeshort.dystopo.sync.crypto.SealedLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T78: the peer-source routes behind the share gate: only sealed, under the code; plain 426. What the areas' routes say is [PeerBlocksTest]'s.
 */
class PeerSourceTest {
    private val code = "7K3MQW2D9XHPT4CA"

    private fun sealed(gate: ShareGate, c: String, method: String, target: String): SealedLink.Response? {
        val frame = SealedLink.sealRequest(c, SealedLink.Request(method, target, ByteArray(0)), ShareGate::randomBytes)
        val r = gate.handle(Request("POST", ShareGate.SEALED_PATH, emptyMap(), frame, loopback = false))
        return if (r.status == 200) SealedLink.openResponse(c, frame, r.body) else null.also { assertEquals(403, r.status) }
    }

    @Test
    fun peerRoutesOnlyThroughTheSealedLink() {
        val seen = ArrayList<Request>()
        val gate = ShareGate(hello = { mapOf("name" to "A") }, sync = { null }, serve = { r ->
            seen += r
            if (r.path == "/peer/areas") Response.json(mapOf("areas" to emptyList<Any>())) else null
        }, newCode = { code })
        val ok = sealed(gate, code, "GET", "/peer/areas?by=bbbbbbbb")!!
        assertEquals(200, ok.status)
        assertTrue(ok.body.decodeToString().contains("\"areas\""))
        assertEquals("bbbbbbbb", seen.single().query["by"])
        assertEquals(false, seen.single().loopback)
        // Not served by the peer routes: a sealed 404, as before.
        assertEquals(404, sealed(gate, code, "GET", "/tracks")!!.status)
        // A wrong code reaches nothing; plain requests for the peer routes are refused like the sync routes.
        assertEquals(null, sealed(gate, "7K3MQW2D9XHPT4CB", "GET", "/peer/areas"))
        assertEquals(2, seen.size)
        assertEquals(426, gate.handle(Request("GET", "/peer/areas", emptyMap(), ByteArray(0), loopback = false)).status)
        assertEquals(426, gate.handle(Request("GET", "/peer/areas/0123456789abcdef/blocks", mapOf("blocks" to "1"), ByteArray(0), loopback = false)).status)
        assertEquals(2L, gate.plainRefused)
        assertEquals(1L, gate.refused)
        // Without peer routes (a phone sharing sync only) the same request is a sealed 404.
        val syncOnly = ShareGate(hello = { emptyMap() }, sync = { null }, newCode = { code })
        assertEquals(404, sealed(syncOnly, code, "GET", "/peer/areas")!!.status)
    }
}
