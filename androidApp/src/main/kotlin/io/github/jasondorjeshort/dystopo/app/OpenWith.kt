package io.github.jasondorjeshort.dystopo.app

import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import io.github.jasondorjeshort.dystopo.app.firstrun.ImportPicker
import io.github.jasondorjeshort.dystopo.app.packs.PackManager
import io.github.jasondorjeshort.dystopo.app.packs.PacksUi
import io.github.jasondorjeshort.dystopo.app.routing.RouteImportPicker
import io.github.jasondorjeshort.dystopo.app.trips.Trips
import java.io.FilterInputStream
import java.io.InputStream
import java.util.Locale

/**
 * T505 (the idea of 2026-12-11; the owner, 2026-12-13, on the filters: "GPX, packs + generic"): **Open with Dystopo.** A GPX
 * file or a map pack tapped in a file manager, a mail or a chat (`ACTION_VIEW` on a `content:` URI) or handed over from a
 * share sheet (`ACTION_SEND` with `EXTRA_STREAM`) opens here. The manifest's two filters on [MainActivity] take the types of
 * [OpenWithRule.TYPES]: GPX's own and its common mislabels, `.pmtiles`', and the generic `application/octet-stream`,
 * `application/xml` and `text/xml` many apps send instead (no `*` type). [MainActivity] is `singleTask`: a file opened while
 * the app runs reaches [install]'s `onNewIntent` listener, beside `DeepLink.install`; one that starts the app is the launch
 * intent.
 *
 * What the file is: [OpenWithRule.kind] from its first bytes (a `<gpx` element; the PMTiles magic), else its display name's
 * extension (read from the provider's `OpenableColumns`, [nameAndSize], the pickers' shared reader), else the intent's type.
 * - A GPX goes to the Routes list's own import ([RouteImportPicker.importUri]): routes open on the map with the import's
 *   sentence on their card; a file with a track and no route goes to the tracks; whatever opens no route says its end
 *   sentence ([ImportText]) in a short line at the bottom of the screen (a toast).
 * - A pack opens the Offline maps list and is copied by the in-app import's own entry ([ImportPicker.importSources]): off the
 *   main thread, after the download path's storage check, its progress on the list's import line ("Importing <file>: 3 of 9 MB"),
 *   paused while no screen of the app is up (ADR 0071: work the user can see; no notification is added), then becomes an area as
 *   a picked file does ([PackManager.importArea], T585): the list shows its row, the map moves to it.
 * - Anything else shows [OpenWithRule.unsupportedLine] in a toast ("Not a GPX file or offline map: notes.txt").
 *
 * The stream is read at once, while the sender's grant lasts (a VIEW's grant lives with the activity). An intent is handled
 * once: a relaunch from Recents (`FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY`) and a recreated activity's old intent are left alone.
 * `GET /openwith` (debug, [OpenWithRoutes]) has the last result. `.dsync` bundles and `geo:` links are out of scope.
 */
object OpenWith {
    const val TAG = "DystopoOpenWith"

    /** How many files were handled this process, and the last one's result (`GET /openwith`). */
    @Volatile var count = 0
        private set
    @Volatile var last: Map<String, Any?>? = null
        private set

    private val main = Handler(Looper.getMainLooper())

    /** Debug (`POST /openwith/hold?msPerMb=`): the next pack copy waits this long at each MB, for a frame of its line; used once. */
    @Volatile var holdMsPerMb = 0L
    private val seen = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Intent, Boolean>())

    /** The launch intent, then every intent that reaches the running activity. */
    fun install(activity: ComponentActivity, restored: Boolean) {
        if (!restored) handle(activity.intent)
        activity.addOnNewIntentListener { handle(it) }
    }

    /** Takes [intent] when it is a VIEW of a `content:` URI or a SEND; true when it did (the work runs on a thread of its own). */
    fun handle(intent: Intent?): Boolean {
        intent ?: return false
        val action = intent.action
        val uri = when (action) {
            Intent.ACTION_VIEW -> intent.data?.takeIf { it.scheme == "content" } ?: return false
            Intent.ACTION_SEND -> stream(intent)
            else -> return false
        }
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return false
        synchronized(seen) { if (!seen.add(intent)) return false }
        val type = intent.type
        val verb = if (action == Intent.ACTION_SEND) "send" else "view"
        Thread({ open(uri, type, verb) }, "dystopo-open-with").apply { isDaemon = true }.start()
        return true
    }

    @Suppress("DEPRECATION") // the typed getParcelableExtra is API 33
    private fun stream(intent: Intent): Uri? =
        (intent.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? Uri) ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri

    /** The provider's display name and size of [uri] (either null where it does not say); the pickers read it here too. */
    fun nameAndSize(uri: Uri): Pair<String?, Long?> {
        var name: String? = null
        var size: Long? = null
        runCatching {
            DystopoApp.instance.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = if (c.isNull(0)) null else c.getString(0)
                    size = if (c.columnCount > 1 && !c.isNull(1)) c.getLong(1) else null
                }
            }
        }
        return name to size
    }

    /** T585: when the file behind [uri] was last changed, where its provider says it. */
    fun dateOf(uri: Uri): Long? = runCatching {
        val column = android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED
        DystopoApp.instance.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { c ->
            c.getColumnIndex(column).takeIf { it >= 0 && c.moveToFirst() && !c.isNull(it) }?.let(c::getLong)?.takeIf { it > 0 }
        }
    }.getOrNull()

    private fun open(uri: Uri?, type: String?, verb: String) {
        count++
        val base = linkedMapOf<String, Any?>("n" to count, "action" to verb, "type" to type, "at" to System.currentTimeMillis())
        if (uri == null) {
            finish(base + mapOf("kind" to OpenWithRule.Kind.UNSUPPORTED.word, "error" to "no file in the intent"), OpenWithRule.unsupportedLine(null))
            return
        }
        val (name, size) = nameAndSize(uri)
        base["name"] = name
        base["size"] = size
        val head = try {
            DystopoApp.instance.contentResolver.openInputStream(uri)?.use { OpenWithRule.readHead(it) } ?: error("the provider gave no stream")
        } catch (e: Exception) {
            Log.w(TAG, "open with: cannot read the file", e)
            finish(base + mapOf("kind" to "unreadable", "error" to (e.message ?: e.javaClass.simpleName)), "Could not read ${name ?: "the file"}")
            return
        }
        val d = OpenWithRule.decide(name, type, head)
        base["kind"] = d.kind.word
        base["by"] = d.by
        when (d.kind) {
            OpenWithRule.Kind.ROUTE -> {
                main.post { if (PacksUi.visible) PacksUi.visible = false } // the route opens on the map, not under the list
                // On the trips worker, after any list refresh already queued there (as the Routes list's Import does).
                Trips.background {
                    RouteImportPicker.importUri(uri)
                    val r = RouteImportPicker.last
                    val opened = (r?.get("imported") as? List<*>)?.isNotEmpty() == true
                    // A route that opened carries the sentence on its card; tracks, "already added" and a failure say it here.
                    val line = if (opened) null else (r?.get("message") ?: r?.get("error")) as? String
                    finish(base + mapOf("result" to r), line)
                }
            }
            OpenWithRule.Kind.PACK -> {
                main.post { PacksUi.visible = true } // the Offline maps list: the copy's line, then the pack's row
                val shown = name ?: uri.lastPathSegment ?: "file.pmtiles"
                ImportPicker.importSources(listOf(PackManager.ImportSource(shown, size, dateOf(uri)) {
                    DystopoApp.instance.contentResolver.openInputStream(uri) ?: throw java.io.IOException("cannot open $shown")
                }))
                finish(base + mapOf("import" to "started"), null)
            }
            OpenWithRule.Kind.UNSUPPORTED -> finish(base, OpenWithRule.unsupportedLine(name))
        }
    }

    private fun finish(result: Map<String, Any?>, line: String?) {
        last = result + mapOf("line" to line)
        Log.i(TAG, "open with: ${result["action"]} ${result["kind"]} by ${result["by"]}${line?.let { ": $it" } ?: ""}")
        if (line != null) main.post { Toast.makeText(DystopoApp.instance, line, Toast.LENGTH_LONG).show() }
    }

    /** `GET /openwith`: the count, the last result, and the pack import's own state (it runs on after [last] is written). */
    fun json(): Map<String, Any?> = linkedMapOf(
        "count" to count,
        "last" to last,
        "packImport" to (if (last?.get("kind") == OpenWithRule.Kind.PACK.word) runCatching { PackManager.get().importState }.getOrNull() else null),
        "importLine" to io.github.jasondorjeshort.dystopo.app.firstrun.FirstRun.message,
        "offlineMapsOpen" to PacksUi.visible,
    )

    /**
     * A copy's input that the user can see (ADR 0071): every read waits while no screen of the app is up and no notified job runs
     * ([Foreground.blockForWork]); [progress] hears the bytes read so far at each new MB, and with `paused` true before a wait
     * (the import line's figures).
     */
    class VisibleCopy(input: InputStream, private val progress: (done: Long, paused: Boolean) -> Unit) : FilterInputStream(input) {
        private var done = 0L
        private val hold = holdMsPerMb.also { holdMsPerMb = 0 }

        override fun read(): Int {
            gate()
            return super.read().also { if (it >= 0) moved(1) }
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            gate()
            return super.read(b, off, len).also { if (it > 0) moved(it.toLong()) }
        }

        private fun gate() {
            if (Foreground.workAllowed) return
            progress(done, true)
            Foreground.blockForWork()
            progress(done, false)
        }

        private fun moved(n: Long) {
            val before = done shr 20
            done += n
            if (done shr 20 != before) {
                progress(done, false)
                if (hold > 0) Thread.sleep(hold)
            }
        }
    }
}

/** T505: what a file opened from another app is, and the lines it says. Pure (OpenWithTest). */
internal object OpenWithRule {
    enum class Kind(val word: String) { ROUTE("gpx"), PACK("pack"), UNSUPPORTED("unsupported") }

    /** GPX's own type and the mislabels other apps send for it. */
    val GPX_TYPES = listOf("application/gpx+xml", "application/gpx", "application/x-gpx+xml", "application/x-gpx")
    /** The map pack's type (PMTiles has no registered one; this is the format's own). */
    val PACK_TYPES = listOf("application/vnd.pmtiles")
    /** The generic types many apps label any file with: read by its name and its first bytes. */
    val GENERIC_TYPES = listOf("application/octet-stream", "application/xml", "text/xml")
    /** Every type the manifest's VIEW and SEND filters take (OpenWithTest holds the manifest to this list). */
    val TYPES = GPX_TYPES + PACK_TYPES + GENERIC_TYPES

    /** How many bytes of the file are read to tell GPX from a pack: the fixtures' leading comment runs past 512. */
    const val HEAD_BYTES = 4096

    private val PMTILES_MAGIC = "PMTiles".toByteArray()

    /** What [kind] was told by: `content`, `name` or `type`; `none` for an unsupported file. */
    data class Decision(val kind: Kind, val by: String)

    /**
     * The file's kind: its first bytes when they say ([head] the PMTiles magic, or a `<gpx` element), else the extension of
     * [name] (`.gpx`, `.pmtiles`), else [type] (a GPX type or the pack's; a generic type says nothing), else unsupported.
     */
    fun decide(name: String?, type: String?, head: ByteArray?): Decision {
        sniff(head)?.let { return Decision(it, "content") }
        when (name?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)) {
            "gpx" -> return Decision(Kind.ROUTE, "name")
            "pmtiles" -> return Decision(Kind.PACK, "name")
        }
        val t = type?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        if (t in GPX_TYPES) return Decision(Kind.ROUTE, "type")
        if (t in PACK_TYPES) return Decision(Kind.PACK, "type")
        return Decision(Kind.UNSUPPORTED, "none")
    }

    /** By name and type alone (no bytes). */
    fun kind(name: String?, type: String?): Kind = decide(name, type, null).kind

    /** The kind [head] shows, or null: the PMTiles magic at the start, or a `<gpx` element (after a declaration and comments). */
    fun sniff(head: ByteArray?): Kind? {
        if (head == null || head.isEmpty()) return null
        if (head.size >= PMTILES_MAGIC.size && head.copyOfRange(0, PMTILES_MAGIC.size).contentEquals(PMTILES_MAGIC)) return Kind.PACK
        val text = head.decodeToString().removePrefix("\uFEFF")
        if (!text.trimStart().startsWith("<")) return null
        return if (Regex("<(?:[A-Za-z_][\\w.-]*:)?gpx[\\s>/]").containsMatchIn(text)) Kind.ROUTE else null
    }

    /** Up to [HEAD_BYTES] from the start of [input]. */
    fun readHead(input: InputStream): ByteArray {
        val buf = ByteArray(HEAD_BYTES)
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        return buf.copyOf(n)
    }

    /**
     * The line for a file that is neither (ADR 0031): "Not a GPX file or offline map: notes.txt". What matters first: a toast shows two
     * lines at most and cuts the rest, so a long name is what is cut.
     */
    fun unsupportedLine(name: String?): String = "Not a GPX file or offline map" + if (name.isNullOrBlank()) "" else ": $name"

    /** The import line while a pack copies: "Importing rainier-dem.pmtiles: 3 of 9 MB" ([total] unknown: "3 MB"), paused or not. */
    fun progressLine(file: String, done: Long, total: Long?, paused: Boolean = false): String {
        val mb = done shr 20
        val of = total?.takeIf { it > 0 }?.let { " of ${(it + (1L shl 20) - 1) shr 20} MB" } ?: " MB"
        return "Importing $file: $mb$of" + if (paused) ", paused until Dystopo is open" else ""
    }
}
