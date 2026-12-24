package io.github.jasondorjeshort.dystopo.app.packs

import java.io.File

/**
 * T593: the part files an import copies into the packs folder [dir] ([PackManager.importFiles] deletes its own when it ends).
 * One found when this is made, at the app's start, is of an import that died with its process: up to a whole map's bytes that
 * nothing reads. [clearLeft] deletes those and no other, so an import that begins meanwhile keeps its files.
 */
internal class ImportParts(private val dir: File) {
    private val left: List<File> = dir.listFiles { f -> f.isFile && f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX) }.orEmpty().toList()

    /** A name for file [i] of an import, none of [left]'s. */
    fun next(i: Int): File = generateSequence(System.nanoTime()) { it + 1 }.map { File(dir, "$PREFIX$i-$it$SUFFIX") }.first { it !in left && !it.exists() }

    /** Deletes the files an import before this start left; returns how many went. */
    fun clearLeft(): Int = left.count { it.delete() }

    private companion object {
        const val PREFIX = ".import-"
        const val SUFFIX = ".part"
    }
}
