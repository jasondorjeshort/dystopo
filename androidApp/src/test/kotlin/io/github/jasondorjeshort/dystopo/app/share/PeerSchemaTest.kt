package io.github.jasondorjeshort.dystopo.app.share

import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackCoverage
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** T564: a map tile's schema on the way from one phone to another: in the content type, read by a phone that knows it. */
class PeerSchemaTest {
    @Test
    fun theContentTypeCarriesTheSchema() {
        for (s in MapSchema.entries - MapSchema.UNKNOWN) assertEquals(s.key, PeerServe.schemaIn(PeerServe.tileType(s)))
        assertEquals("application/x-protobuf; schema=outdoors", PeerServe.tileType(MapSchema.OUTDOORS))
        assertEquals("application/x-protobuf", PeerServe.tileType(MapSchema.UNKNOWN), "as an older phone answers")
        assertNull(PeerServe.schemaIn("application/x-protobuf"))
        assertNull(PeerServe.schemaIn("application/x-protobuf; us=12"))
    }

    @Test
    fun aPacksWholeTileHasItsProfilesSchemaAndACutOneNone() {
        val inner = PackPrecedence.tileBounds(12, 662, 1443)
        val next = PackPrecedence.tileBounds(12, 663, 1443)
        val box = PackBounds(inner.minLon, inner.minLat, (next.minLon + next.maxLon) / 2, inner.maxLat)
        fun pack(p: VectorProfile, whole: Boolean = false) = PackCoverage("a", 8, 14, box, p, wholeTiles = whole)
        assertEquals(MapSchema.OUTDOORS, PeerServe.schemaOfPack(pack(VectorProfile.OUTDOORS), 12, 662, 1443))
        assertEquals(MapSchema.UNKNOWN, PeerServe.schemaOfPack(pack(VectorProfile.OUTDOORS), 12, 663, 1443))
        assertEquals(MapSchema.PUBLIC, PeerServe.schemaOfPack(pack(VectorProfile.OPENMAPTILES, whole = true), 12, 663, 1443))
        assertEquals(MapSchema.UNKNOWN, PeerServe.schemaOfPack(pack(VectorProfile.UNKNOWN), 12, 662, 1443))
        assertEquals(MapSchema.UNKNOWN, PeerServe.schemaOfPack(null, 3, 1, 2), "the built-in overview")
    }
}
