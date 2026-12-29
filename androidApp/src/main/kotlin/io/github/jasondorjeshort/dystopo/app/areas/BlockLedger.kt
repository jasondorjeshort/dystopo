package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.WorseNote
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * T573a (ADR 0089 item 6): what no block's file can say of a block of one dataset ([Facts]): that it failed, that what the source has is
 * worse than what is held. What is held, and how old it is, the files say themselves. And for an area how many runs in a row a source refused
 * all that was asked of it ([refusedAll]): a source that says no to everything is not asked three times for each block.
 *
 * One line a change in [file], with all that is known of the block since; the last line of a block counts, and of an area at a dataset. A line that is none, or the
 * last one torn by a kill, is passed over. The file is written anew once more than half of it is out of date. It is not synced: losing it
 * costs a block three more tries, or one more fetch that is refused. While it cannot be written the facts hold in memory.
 *
 * [step] is called before each write and rename, for the tests. Any thread.
 */
internal class BlockLedger(private val file: File, private val step: (Step, File) -> Unit = { _, _ -> }) {
    enum class Step { APPEND, REWRITE, RENAME }

    /**
     * [failedRuns] passes in a row in which the source gave other tiles and not this block's, at its version [failedAt]; [worse] the
     * version that was refused, and when; [kept] (T583b) the version at which the source was asked and had nothing newer for this block: older data,
     * or data it could not name. The block is asked for again all the same; its area's row promises no update meanwhile.
     */
    data class Facts(val failedRuns: Int = 0, val failedAt: BlockVersion? = null, val worse: Pair<BlockVersion, Long>? = null, val kept: BlockVersion? = null)

    private val facts = LinkedHashMap<Pair<BlockKey, String>, Facts>()

    /** By area and dataset: runs in a row in which it refused all, and at which version. */
    private val refusals = LinkedHashMap<Pair<String, String>, Pair<Int, BlockVersion>>()

    /** The lines of the file, those out of date and those that are none with the others. */
    private var lines = 0

    /** The file does not end at a line's end, or has not got what the memory has: the next write writes all of it. */
    private var broken = false

    /** Why the last write failed; null after one that did not. */
    @Volatile var trouble: String? = null
        private set

    init {
        File(file.path + ReplaceFile.TMP_SUFFIX).delete()
        val text = runCatching { file.takeIf { it.isFile }?.readText() }.getOrElse { broken = true; null }.orEmpty()
        val whole = text.substringBeforeLast('\n', "")
        if (whole.length + 1 < text.length || text.isNotEmpty() && whole.isEmpty()) broken = true
        if (whole.isNotEmpty()) for (line in whole.split('\n')) {
            lines++
            val ofArea = parseArea(line)
            if (ofArea != null) {
                if (ofArea.second.first == 0) refusals.remove(ofArea.first) else refusals[ofArea.first] = ofArea.second
                continue
            }
            val (at, f) = parse(line) ?: continue
            if (f == Facts()) facts.remove(at) else facts[at] = f
        }
    }

    @Synchronized
    fun of(key: BlockKey, dataset: String): Facts = facts[key to dataset] ?: Facts()

    /** For the plan: the note on what [dataset] gave of [key]. */
    fun worse(key: BlockKey, dataset: String): WorseNote? = of(key, dataset).worse?.let { WorseNote(dataset, it.first, it.second) }

    /** Three failed passes at one version: not asked again before a tap ([clear]) or another version. */
    fun isHeldBack(key: BlockKey, dataset: String, version: BlockVersion): Boolean = of(key, dataset).let { it.failedRuns >= HOLD_BACK_RUNS && it.failedAt == version }

    fun failed(key: BlockKey, dataset: String, version: BlockVersion) = change(key, dataset) { it.copy(failedRuns = if (it.failedAt == version) it.failedRuns + 1 else 1, failedAt = version) }

    fun refused(key: BlockKey, note: WorseNote) = change(key, note.dataset) { it.copy(failedRuns = 0, failedAt = null, worse = note.version to note.atMs) }

    /** T583b: [Facts.kept] at [version]; null: it is so no longer. */
    fun kept(key: BlockKey, dataset: String, version: BlockVersion?) = change(key, dataset) { it.copy(kept = version) }

    fun isKept(key: BlockKey, dataset: String, version: BlockVersion): Boolean = of(key, dataset).kept == version

    /** The block is written: its file says the rest. */
    fun committed(key: BlockKey, dataset: String) = change(key, dataset) { Facts() }

    /** One more run in which [dataset] refused all that was asked for [area], at one version; how many that makes in a row. */
    @Synchronized
    fun refusedAll(area: String, dataset: String, version: BlockVersion): Int {
        val n = (refusals[area to dataset]?.takeIf { it.second == version }?.first ?: 0) + 1
        refuse(area to dataset, n to version)
        return n
    }

    /** [dataset] gave something for [area]. */
    @Synchronized
    fun gave(area: String, dataset: String) = refuse(area to dataset, null)

    /** [keys] are held back as if each had failed [HOLD_BACK_RUNS] runs. */
    @Synchronized
    fun holdBack(keys: Collection<BlockKey>, dataset: String, version: BlockVersion) {
        val changed = keys.map { it to dataset }.filter { at -> facts[at].let { it == null || it.failedAt != version || it.failedRuns < HOLD_BACK_RUNS } }
        for (at in changed) facts[at] = (facts[at] ?: Facts()).copy(failedRuns = HOLD_BACK_RUNS, failedAt = version)
        write(changed.map { line(it, facts.getValue(it)) })
    }

    /** A tap on [area]: the failures of its [keys] count no more, nor its own; what was refused at a version stays refused. */
    @Synchronized
    fun clear(area: String? = null, keys: (BlockKey) -> Boolean) {
        for (at in refusals.keys.filter { it.first == area }) refuse(at, null)
        for ((at, _) in facts.filter { (at, f) -> f.failedRuns > 0 && keys(at.first) }) change(at.first, at.second) { it.copy(failedRuns = 0, failedAt = null) }
    }

    /** What is known of a block goes with it: [keep] says which are still wanted; and of the [areas] that are no more. */
    @Synchronized
    fun retain(areas: (String) -> Boolean = { true }, keep: (BlockKey) -> Boolean) {
        for (at in refusals.keys.filterNot { areas(it.first) }) refuse(at, null)
        for (at in facts.keys.filterNot { keep(it.first) }) change(at.first, at.second) { Facts() }
    }

    @Synchronized
    private fun change(key: BlockKey, dataset: String, by: (Facts) -> Facts) {
        val at = key to dataset
        val before = facts[at] ?: Facts()
        val after = by(before)
        if (after == before) return
        if (after == Facts()) facts -= at else facts[at] = after
        write(listOf(line(at, after)))
    }

    private fun refuse(at: Pair<String, String>, to: Pair<Int, BlockVersion>?) {
        if (refusals[at] == to) return
        if (to == null) refusals.remove(at) else refusals[at] = to
        write(listOf(line(at, to ?: (0 to BlockVersion()))))
    }

    /** What changed is in memory already. */
    private fun write(more: List<String>) {
        if (more.isEmpty()) return
        try {
            // More than half out of date, counting the lines to come.
            if (broken || lines + more.size > LEAST_LINES && lines + more.size > 2 * (facts.size + refusals.size)) rewrite()
            else {
                broken = true // until the last line is whole
                step(Step.APPEND, file)
                file.parentFile?.mkdirs()
                FileOutputStream(file, true).use { out -> out.write(more.joinToString("") { it + "\n" }.encodeToByteArray()) }
                broken = false
                lines += more.size
            }
            trouble = null
        } catch (e: IOException) {
            broken = true
            trouble = e.message ?: e.toString()
        }
    }

    private fun rewrite() {
        file.parentFile?.mkdirs()
        step(Step.REWRITE, file)
        val all = facts.map { (at, f) -> line(at, f) } + refusals.map { (at, r) -> line(at, r) }
        ReplaceFile.write(file, all.joinToString("") { it + "\n" }) { a, b -> step(Step.RENAME, b); ReplaceFile.atomicRename(a, b) }
        lines = all.size
        broken = false
    }

    private fun line(at: Pair<BlockKey, String>, f: Facts): String = at.first.let { k ->
        MiniJson.encode(listOf(k.layer.route, k.z, k.x, k.y, at.second, f.failedRuns, f.failedAt?.let(::list), f.worse?.let { list(it.first) + it.second }) + listOfNotNull(f.kept?.let(::list)))
    }

    private fun line(at: Pair<String, String>, r: Pair<Int, BlockVersion>): String = MiniJson.encode(listOf(AREA, at.first, at.second, r.first, list(r.second)))

    private fun list(v: BlockVersion): List<Any?> = listOf(v.name, v.dataMs)

    private fun version(v: Any?) = (v as List<*>?)?.let { BlockVersion(it[0] as String?, (it[1] as Number?)?.toLong()) }

    /** The line of an area; null for any other. */
    private fun parseArea(line: String): Pair<Pair<String, String>, Pair<Int, BlockVersion>>? = try {
        line.takeIf { AREA in it }?.let { MiniJson.parse(it) as List<*> }?.takeIf { it[0] == AREA }?.let { l -> (l[1] as String to l[2] as String) to ((l[3] as Number).toInt() to version(l[4])!!) }
    } catch (e: RuntimeException) {
        null
    }

    private fun parse(line: String): Pair<Pair<BlockKey, String>, Facts>? = try {
        val l = MiniJson.parse(line) as List<*>
        fun int(i: Int) = (l[i] as Number).toInt()
        val key = BlockKey(BlockLayer.entries.first { it.route == l[0] }, int(1), int(2), int(3))
        (key to l[4] as String) to Facts(int(5), version(l[6]), version(l[7])?.let { it to ((l[7] as List<*>)[2] as Number).toLong() }, version(l.getOrNull(8)))
    } catch (e: RuntimeException) {
        null
    }

    companion object {
        const val HOLD_BACK_RUNS = 3

        /** What an area's line begins with, where a block's has its layer. */
        private const val AREA = "area"

        /** Under this the file is not worth writing anew. */
        const val LEAST_LINES = 64
    }
}
