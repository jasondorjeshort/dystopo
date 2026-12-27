package io.github.jasondorjeshort.dystopo.app.share

import io.github.jasondorjeshort.dystopo.app.areas.CachedRows
import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.LooseTiles
import io.github.jasondorjeshort.dystopo.app.online.SchemaMarks
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.PackCoverage
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import java.nio.file.Files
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

    /** T572a: a peer asks by the copy's name and gets the tile of a block with the schema the block says, whatever the ledger knows. */
    @Test
    fun aTileInABlockIsServedWithItsOwnSchema() {
        val dir = Files.createTempDirectory("peer-block").toFile()
        try {
            val cache = TileCache(java.io.File(dir, "tiles"), 1L shl 20)
            val none = object : SchemaMarks {
                override fun mark(tileKey: String, schema: MapSchema) {}
                override fun schemaOf(tileKey: String): MapSchema? = null
            }
            BlockStore(java.io.File(dir, "blocks")).use { store ->
                val held = BothStores(store, LooseTiles(cache, { CachedRows() }) { none })
                val key = BlockKey(BlockLayer.MAP, 9, 82, 180)
                store.commit(BlockContent(key, BlockGather.metaOf("s/osm@v1"), 10, mapOf(0 to BlockTile(byteArrayOf(1, 2), MapSchema.OUTDOORS))))
                assertEquals(listOf<Byte>(1, 2), held.read("s/osm@v1", "9/82/180.pbf")?.toList())
                assertEquals("outdoors", PeerServe.schemaIn(PeerServe.tileType(held.schema("s/osm@v1", "9/82/180.pbf") ?: MapSchema.UNKNOWN)))
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
