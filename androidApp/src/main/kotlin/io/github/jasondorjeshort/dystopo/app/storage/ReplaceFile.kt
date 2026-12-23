package io.github.jasondorjeshort.dystopo.app.storage

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * T592: the one way a finished file takes the place of an older one. The new file is written beside the target under another
 * name, synced, then renamed over the target. The target is never deleted first: deleting and then renaming loses the old
 * file and the new one when the rename fails or the process dies between the two.
 *
 * What a reader finds under the target's name if the process dies: before the rename, the old file whole; after it, the new
 * file whole (synced first, so a power cut does not leave the new name over missing bytes). There is no moment between:
 * a rename within a folder is one step on Android (`rename(2)`), and `Files.move` with `ATOMIC_MOVE` (API 26, the app's
 * minimum) is that call; `File.renameTo` refuses an existing target on Windows, where the unit tests run. When the rename
 * fails, the old file stands, the new one stays under its own name for the caller, and an [IOException] says so.
 *
 * The `rename` and `delete` parameters are for the tests (`ReplaceFileTest`).
 */
object ReplaceFile {
    /** What [write]'s temporary file adds to the target's name. */
    const val TMP_SUFFIX = ".tmp"

    /** One file to put in place: [part] becomes [target]; [old], the file it replaces, may have another name or folder. */
    class Swap(val part: File, val target: File, val old: File? = target)

    fun atomicRename(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** Puts [part] in the place of [target]. Throws an [IOException] when it cannot; [target] is then as it was. */
    fun replace(part: File, target: File, rename: (File, File) -> Unit = ::atomicRename) = replace(Swap(part, target), rename)

    private fun replace(s: Swap, rename: (File, File) -> Unit) {
        try {
            FileChannel.open(s.part.toPath(), StandardOpenOption.WRITE).use { it.force(true) }
            rename(s.part, s.target)
        } catch (e: IOException) {
            val kept = if (s.target.isFile || s.old?.isFile == true) "; the old file is kept" else ""
            throw IOException("${s.target.name} could not be saved$kept", e)
        }
    }

    /**
     * Puts each of [swaps] in place, in order, and only when all are deletes the old files that have another path. Stopped or
     * failed between two of them, each is the new file or the old one, whole. Stopped before the last delete, an old file under
     * another name is left beside its replacement. Returns the old files deleted.
     */
    fun replaceAll(swaps: List<Swap>, rename: (File, File) -> Unit = ::atomicRename, delete: (File) -> Boolean = File::delete): List<File> {
        for (s in swaps) replace(s, rename)
        val targets = swaps.map { it.target.absolutePath }.toSet()
        return swaps.mapNotNull { it.old }.filter { it.absolutePath !in targets && delete(it) }
    }

    /** Writes [text] as the whole of [target], through a file of that name and [TMP_SUFFIX] beside it. */
    fun write(target: File, text: String, rename: (File, File) -> Unit = ::atomicRename) {
        val tmp = File(target.absoluteFile.parentFile, target.name + TMP_SUFFIX)
        tmp.writeText(text)
        replace(tmp, target, rename)
    }
}
