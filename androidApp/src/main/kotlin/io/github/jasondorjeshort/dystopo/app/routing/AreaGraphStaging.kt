package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.app.FileRangeSource
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.pmtiles.ByteSink
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.routing.GraphBuildSize
import io.github.jasondorjeshort.dystopo.routing.GraphStaging
import io.github.jasondorjeshort.dystopo.routing.GraphTileArchive
import io.github.jasondorjeshort.dystopo.routing.GraphTileFile
import io.github.jasondorjeshort.dystopo.routing.PartitionedGraphBuild
import io.github.jasondorjeshort.dystopo.routing.RoutingGraphBuilder
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * T472: an area's graph (layer A) built by partitions on the phone and read on demand: the file side of [AreaRouting], with
 * no Android call in it, so the app's JVM tests run it whole (`AreaGraphStagingTest`). The seam T457 inherits: its per-cell
 * graphs reuse [AreaGraphStaging] and [AreaGraphFiles.build] unchanged, swapping only the input.
 *
 * - **The staging** ([AreaGraphStaging], a [GraphStaging] in a file): [PartitionedGraphBuild] appends one record per partition
 *   as it is built, each framed by its length and CRC-32 and synced; opening drops a torn last record (a kill while writing it),
 *   so a build stopped by a kill, a refusal or a changed area resumes after the last whole record. Its file is
 *   `<area id>-graph.<key>.staging` beside the graph ([AreaGraphFiles.stagingFor]): `<key>` is a hash of the area's fingerprint
 *   (`AreaRouting.stampOf`: its id, versions, tiles, bytes and download), so tiles added mid-download start a new staging and
 *   the old one is deleted ([AreaGraphFiles.discardStagings]).
 * - **The build** ([AreaGraphFiles.build]): the graph file is written body by body to `<file>.tmp` and renamed over the graph
 *   when whole; the staging is then deleted. Nothing holds the whole graph in memory.
 * - **The size** ([AreaGraphFiles.measure]): each partition's routable vertices from an even sample of its tiles
 *   ([PART_SAMPLE] at most), scaled to its tile count; the heap guard admits the densest partition's estimate
 *   ([Sizes.densestEstimateBytes]), and [Sizes.whole] is what one pass would have asked (reported, never admitted).
 * - **The read** ([AreaGraphFiles.open]): the file opened for ranged reads as a pack's graph is (`RoutePlanner.open`): its
 *   header now, its z11 tiles as routes reach them through `TiledGraph` and the routing tile cache.
 */
class AreaGraphStaging(private val file: File) : GraphStaging, AutoCloseable {
    private val raf = RandomAccessFile(file.apply { absoluteFile.parentFile?.mkdirs() }, "rw")
    private val offsets = ArrayList<Long>()
    private val lengths = ArrayList<Int>()

    /** Bytes dropped from a torn tail when it opened. */
    var dropped = 0L
        private set

    init {
        var pos = 0L
        val end = raf.length()
        while (pos + 8 <= end) {
            raf.seek(pos)
            val len = raf.readInt()
            val crc = raf.readInt()
            if (len < 0 || pos + 8 + len > end) break
            val b = ByteArray(len).also { raf.readFully(it) }
            if (crc32(b) != crc) break
            offsets += pos + 8; lengths += len
            pos += 8 + len
        }
        dropped = end - pos
        if (dropped > 0) raf.setLength(pos)
    }

    override val size: Int get() = offsets.size

    override fun record(index: Int): ByteArray {
        raf.seek(offsets[index])
        return ByteArray(lengths[index]).also { raf.readFully(it) }
    }

    override fun append(record: ByteArray) {
        val pos = raf.length()
        raf.seek(pos)
        raf.writeInt(record.size); raf.writeInt(crc32(record)); raf.write(record)
        raf.fd.sync()
        offsets += pos + 8; lengths += record.size
    }

    override fun clear() { raf.setLength(0); offsets.clear(); lengths.clear() }

    override fun close() = raf.close()

    private fun crc32(b: ByteArray): Int = java.util.zip.CRC32().apply { update(b) }.value.toInt()
}

/** T472: an area graph's partitions measured before its build ([AreaGraphFiles.measure]). */
class PartSize(val x: Int, val y: Int, val tiles: Int, val sampledTiles: Int, val sampledVertices: Long, val vertices: Long) {
    /** The peak heap the guard asks for this partition's build ([RoutingGraphBuilder.estimatePeakBytes]). */
    val estimateBytes: Long get() = RoutingGraphBuilder.estimatePeakBytes(vertices)

    fun json(): Map<String, Any?> = linkedMapOf(
        "x" to x, "y" to y, "tiles" to tiles, "sampledTiles" to sampledTiles, "vertices" to vertices, "estimateBytes" to estimateBytes,
    )
}

/** T472: every partition's size and the whole area's (what one pass would have asked). */
class Sizes(val parts: List<PartSize>, val whole: GraphBuildSize, val ms: Long) {
    private val byKey = parts.associateBy { key(it.x, it.y) }
    val densest: PartSize? = parts.maxByOrNull { it.vertices }

    /** What the heap guard admits before the build: the densest partition's estimate (0 with no partition). */
    val densestEstimateBytes: Long get() = densest?.estimateBytes ?: 0L

    /** Partition ([x], [y])'s estimate, or the densest's for a partition not measured. */
    fun estimateOf(x: Int, y: Int): Long = byKey[key(x, y)]?.estimateBytes ?: densestEstimateBytes

    fun json(): Map<String, Any?> = linkedMapOf(
        "partitions" to parts.size, "sampledTiles" to parts.sumOf { it.sampledTiles }, "ms" to ms,
        "densest" to densest?.json(), "onePassEstimateBytes" to whole.estimateBytes,
    )

    /** T578a: these partitions with [other]'s, each measured on its own as its turn to be built came. */
    operator fun plus(other: Sizes): Sizes = (parts + other.parts).let { all ->
        Sizes(all, GraphBuildSize(whole.zoom, whole.tiles + other.whole.tiles, 0L, whole.sampledTiles + other.whole.sampledTiles, whole.sampledVertices + other.whole.sampledVertices, whole.vertices + other.whole.vertices), ms + other.ms)
    }

    private companion object {
        fun key(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)
    }
}

object AreaGraphFiles {
    /** Tiles sampled per partition for its estimate (a z11 partition holds at most 64 z14 tiles). */
    const val PART_SAMPLE = 8

    /**
     * Pure but for [read] and [clock]: the partitions of tiles [ids] at zoom [z] ([PartitionedGraphBuild.partitions]), each's
     * routable vertices from up to [perPart] of its tiles spread evenly over its id order, scaled to its tile count; and the
     * whole area's size as their sum. [z] must be at least [PartitionedGraphBuild.ZOOM].
     */
    fun measure(
        z: Int, ids: List<Long>, perPart: Int = PART_SAMPLE, openMapTiles: Boolean = true, clock: () -> Long = { 0L },
        read: (Int, Int, Int) -> ByteArray?,
    ): Sizes {
        val t0 = clock()
        val out = ArrayList<PartSize>()
        var sampledTiles = 0
        var sampledVertices = 0L
        for (p in PartitionedGraphBuild.partitions(z, ids)) {
            val n = minOf(p.ids.size, perPart.coerceAtLeast(1))
            var v = 0L
            for (k in 0 until n) {
                val t = TileIds.toZxy(p.ids[(k.toLong() * p.ids.size / n).toInt()])
                v += RoutingGraphBuilder.routableVertices(runCatching { read(t.z, t.x, t.y) }.getOrNull(), openMapTiles)
            }
            sampledTiles += n; sampledVertices += v
            out += PartSize(p.x, p.y, p.ids.size, n, v, if (n == 0) 0L else v * p.ids.size / n)
        }
        val whole = GraphBuildSize(z, ids.size, 0L, sampledTiles, sampledVertices, out.sumOf { it.vertices })
        return Sizes(out, whole, clock() - t0)
    }

    private val STAGING = Regex("""^(.+)-graph\.[0-9a-f]{16}\.staging$""")

    /** The staging of [graphFile]'s build for an area whose fingerprint is [stamp]: `<id>-graph.<hash>.staging` beside it. */
    fun stagingFor(graphFile: File, stamp: String): File =
        File(graphFile.absoluteFile.parentFile, graphFile.name.removeSuffix(".idx") + "." + hash(stamp) + ".staging")

    /** The area id a staging file belongs to ([stagingFor]'s name), or null for any other file. */
    fun stagingArea(f: File): String? = STAGING.matchEntire(f.name)?.groupValues?.get(1)

    /** Deletes [graphFile]'s stagings other than [keep] (the area's fingerprint changed: tiles added mid-download). */
    fun discardStagings(graphFile: File, keep: File?): Int {
        val prefix = graphFile.name.removeSuffix(".idx") + "."
        return graphFile.absoluteFile.parentFile?.listFiles { f -> f.name.startsWith(prefix) && f.name.endsWith(".staging") && f.name != keep?.name }
            .orEmpty().count { it.delete() }
    }

    /** 64-bit FNV-1a of [s], as 16 hex digits. */
    fun hash(s: String): String {
        var h = -0x340d631b7bdddcdbL
        for (b in s.encodeToByteArray()) { h = h xor (b.toLong() and 0xFF); h *= 0x100000001b3L }
        return java.lang.Long.toHexString(h).padStart(16, '0')
    }

    /**
     * Builds [input] with [builder] by partitions into [graphFile]: staged in [stagingFile] (resumed after its last whole
     * record), the file written to `<graphFile>.tmp` body by body and renamed over [graphFile] when whole, then the staging
     * deleted. [onStart] hears each partition before its build (it may throw to stop: the staging keeps what was built).
     */
    fun build(
        builder: PartitionedGraphBuild, input: PartitionedGraphBuild.Input, graphFile: File, stagingFile: File,
        onStart: (Int, PartitionedGraphBuild.Partition) -> Unit = { _, _ -> }, onPartition: (PartitionedGraphBuild.PartReport) -> Unit = {},
    ): PartitionedGraphBuild.Result {
        val tmp = File(graphFile.path + ".tmp")
        val result = AreaGraphStaging(stagingFile).use { staging ->
            BufferedOutputStream(FileOutputStream(tmp), 1 shl 16).use { os ->
                builder.build(input, staging, ByteSink { os.write(it) }, onPartition = onPartition, onStart = onStart)
            }
        }
        if (result.complete) {
            ReplaceFile.replace(tmp, graphFile)
            stagingFile.delete()
        } else tmp.delete()
        return result
    }

    /** [graphFile] opened for ranged reads: its header now, its tiles on demand. The source is closed when the graph is dropped. */
    fun open(graphFile: File): Pair<GraphTileArchive, FileRangeSource> {
        val src = FileRangeSource(graphFile)
        return try {
            GraphTileFile.open { offset, length -> src.read(offset, length) } to src
        } catch (e: Exception) {
            src.close()
            throw e
        }
    }

    /** [bytes] (a one-pass build's file) written to `<graphFile>.tmp` and renamed over [graphFile]. */
    fun write(graphFile: File, bytes: ByteArray) {
        val tmp = File(graphFile.path + ".tmp")
        tmp.writeBytes(bytes)
        ReplaceFile.replace(tmp, graphFile)
    }
}
