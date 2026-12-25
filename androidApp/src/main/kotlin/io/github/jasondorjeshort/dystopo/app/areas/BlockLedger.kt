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
 * worse than what is held, that it was looked at. What is held, and how old it is, the files say themselves.
 *
 * One line a change in [file], with all that is known of the block since; the last line of a block counts. A line that is none, or the
 * last one torn by a kill, is passed over. The file is written anew once more than half of it is out of date. It is not synced: losing it
 * costs a block three more tries, or one more fetch that is refused. While it cannot be written the facts hold in memory.
 *
 * [step] is called before each write and rename, for the tests. Any thread.
 */
internal class BlockLedger(private val file: File, private val step: (Step, File) -> Unit = { _, _ -> }) {
    enum class Step { APPEND, REWRITE, RENAME }

    /**
     * [failedRuns] passes in a row in which the source gave other tiles and not this block's, at its version [failedAt]; [worse] the
     * version that was refused, and when; [lookedAtMs] when it was last found that nothing needs to be fetched.
     */
    data class Facts(val failedRuns: Int = 0, val failedAt: BlockVersion? = null, val worse: Pair<BlockVersion, Long>? = null, val lookedAtMs: Long = 0L)

    private val facts = LinkedHashMap<Pair<BlockKey, String>, Facts>()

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

    fun looked(key: BlockKey, dataset: String, atMs: Long) = change(key, dataset) { it.copy(lookedAtMs = atMs) }

    /** The block is written: its file says the rest. */
    fun committed(key: BlockKey, dataset: String) = change(key, dataset) { Facts() }

    /** A tap: the failures of [keys] count no more; what was refused at a version stays refused. */
    @Synchronized
    fun clear(keys: (BlockKey) -> Boolean) {
        for ((at, _) in facts.filter { (at, f) -> f.failedRuns > 0 && keys(at.first) }) change(at.first, at.second) { it.copy(failedRuns = 0, failedAt = null) }
    }

    /** What is known of a block goes with it: [keep] says which are still wanted. */
    @Synchronized
    fun retain(keep: (BlockKey) -> Boolean) {
        for (at in facts.keys.filterNot { keep(it.first) }) change(at.first, at.second) { Facts() }
    }

    @Synchronized
    private fun change(key: BlockKey, dataset: String, by: (Facts) -> Facts) {
        val at = key to dataset
        val before = facts[at] ?: Facts()
        val after = by(before)
        if (after == before) return
        if (after == Facts()) facts -= at else facts[at] = after
        try {
            // More than half out of date, counting the line to come.
            if (broken || lines + 1 > LEAST_LINES && lines + 1 > 2 * facts.size) rewrite()
            else {
                broken = true // until the line is whole
                step(Step.APPEND, file)
                file.parentFile?.mkdirs()
                FileOutputStream(file, true).use { it.write((line(at, after) + "\n").encodeToByteArray()) }
                broken = false
                lines++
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
        ReplaceFile.write(file, facts.entries.joinToString("") { (at, f) -> line(at, f) + "\n" }) { a, b -> step(Step.RENAME, b); ReplaceFile.atomicRename(a, b) }
        lines = facts.size
        broken = false
    }

    private fun line(at: Pair<BlockKey, String>, f: Facts): String = at.first.let { k ->
        MiniJson.encode(listOf(k.layer.route, k.z, k.x, k.y, at.second, f.failedRuns, f.failedAt?.let(::list), f.worse?.let { list(it.first) + it.second }, f.lookedAtMs))
    }

    private fun list(v: BlockVersion): List<Any?> = listOf(v.name, v.dataMs)

    private fun parse(line: String): Pair<Pair<BlockKey, String>, Facts>? = try {
        val l = MiniJson.parse(line) as List<*>
        fun int(i: Int) = (l[i] as Number).toInt()
        fun version(v: Any?) = (v as List<*>?)?.let { BlockVersion(it[0] as String?, (it[1] as Number?)?.toLong()) }
        val key = BlockKey(BlockLayer.entries.first { it.route == l[0] }, int(1), int(2), int(3))
        (key to l[4] as String) to Facts(int(5), version(l[6]), version(l[7])?.let { it to ((l[7] as List<*>)[2] as Number).toLong() }, (l[8] as Number).toLong())
    } catch (e: RuntimeException) {
        null
    }

    companion object {
        const val HOLD_BACK_RUNS = 3

        /** Under this the file is not worth writing anew. */
        const val LEAST_LINES = 64
    }
}
