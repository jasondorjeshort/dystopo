package io.github.jasondorjeshort.dystopo.app.firstrun

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.packs.PackManager
import java.io.File
import java.io.FileInputStream
import io.github.jasondorjeshort.dystopo.app.objectIntStateOf

/**
 * T79: "Import pack files": the system file picker (several files at once: the `-dem.pmtiles` and the
 * optional `-outdoors.pmtiles`, from Downloads, a USB stick or a cloud drive), then
 * [PackManager.importArea] on a background thread (T585: the files become an area). The picker is launched by [ImportPickerHost], drawn once
 * in the map screen; anything may ask for it through [request] (the first-run card, the pack list,
 * `POST /packs/import/pick` in debug builds).
 */
object ImportPicker {
    /** Picker requests; the host launches once per new value. */
    var requests by objectIntStateOf(0)
    private var handled = 0
    @Volatile var launches = 0
        private set

    /** PMTiles has no registered MIME type on phones; files come as octet-stream or anything. */
    val MIME = arrayOf("application/octet-stream", "application/vnd.pmtiles", "*/*")

    fun request() {
        requests++
    }

    internal fun take(req: Int): Boolean = (req > handled).also { if (it) handled = req }
    internal fun launched() {
        launches++
    }

    /** Imports the picked [uris] (background thread). */
    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val app = DystopoApp.instance
        val sources = uris.map { uri ->
            val (name, size) = io.github.jasondorjeshort.dystopo.app.OpenWith.nameAndSize(uri) // T505: the reader Open with shares
            PackManager.ImportSource(name ?: uri.lastPathSegment ?: "file.pmtiles", size, io.github.jasondorjeshort.dystopo.app.OpenWith.dateOf(uri)) {
                app.contentResolver.openInputStream(uri) ?: throw java.io.IOException("cannot open $name")
            }
        }
        start(sources)
    }

    /** Imports files by path (debug builds: `POST /packs/import?dem=&osm=`); relative paths are under the app's external files dir. */
    fun importPaths(dem: String, osm: String?, name: String?, graph: String? = null): Map<String, Any?> {
        val app = DystopoApp.instance
        fun file(p: String): File {
            val f = File(p).let { if (it.isAbsolute) it else File(app.getExternalFilesDir(null), p) }
            require(f.isFile) { "no file $f" }
            return f
        }
        val files = listOfNotNull(file(dem), osm?.let(::file), graph?.let(::file)) // T189: and the optional routing graph
        return PackManager.get(app).importArea(files.map { f -> PackManager.ImportSource(f.name, f.length(), f.lastModified()) { FileInputStream(f) } }, name)
    }

    /**
     * T505: the one entry for files from the picker and from Open with: on a thread of its own, the download path's storage check
     * on the known sizes ([io.github.jasondorjeshort.dystopo.app.packs.PackDownloader.shortBy]), then the copy as a job the user
     * sees ([io.github.jasondorjeshort.dystopo.app.OpenWith.VisibleCopy]: its figures on the import line, paused while no screen
     * of the app is up, ADR 0071), then [PackManager.importArea].
     */
    fun importSources(sources: List<PackManager.ImportSource>) = start(sources)

    private fun start(sources: List<PackManager.ImportSource>) {
        FirstRun.message = "Importing ${sources.joinToString { it.displayName }}..."
        Thread({
            FirstRun.message = try {
                val manager = PackManager.get(DystopoApp.instance)
                val need = sources.sumOf { it.size ?: 0L } // T505
                manager.downloads.shortBy(need)?.takeIf { need > 0 }?.let { short ->
                    throw java.io.IOException(io.github.jasondorjeshort.dystopo.app.packs.DownloadStatus.spaceSentence(short))
                }
                val seen = sources.map { s ->
                    PackManager.ImportSource(s.displayName, s.size, s.modified) {
                        io.github.jasondorjeshort.dystopo.app.OpenWith.VisibleCopy(s.open()) { done, paused ->
                            FirstRun.message = io.github.jasondorjeshort.dystopo.app.OpenWithRule.progressLine(s.displayName, done, s.size, paused)
                        }
                    }
                }
                val r = manager.importArea(seen)
                (if (r["again"] == true) "This file is on the phone already: ${r["name"]}" else "Added ${r["name"]}") +
                    if (r["labels"] == false) " (no label fonts on this phone yet: set a server in ${Screens.SETTINGS} › ${Screens.SOURCES} to fetch them)" else ""
            } catch (e: Exception) {
                "Import failed: ${e.message ?: e.javaClass.simpleName}"
            }
        }, "dystopo-pack-import").apply { isDaemon = true }.start()
    }
}

/** Hosts the file picker launcher; drawn once in the map screen. */
@Composable
fun ImportPickerHost() {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        ImportPicker.importUris(uris)
    }
    val req = ImportPicker.requests
    LaunchedEffect(req) {
        if (ImportPicker.take(req)) {
            ImportPicker.launched()
            launcher.launch(ImportPicker.MIME)
        }
    }
}
