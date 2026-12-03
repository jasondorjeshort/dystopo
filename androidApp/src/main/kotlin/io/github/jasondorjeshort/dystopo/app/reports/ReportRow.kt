package io.github.jasondorjeshort.dystopo.app.reports

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jasondorjeshort.dystopo.app.settings.Accent
import io.github.jasondorjeshort.dystopo.app.settings.Ink
import io.github.jasondorjeshort.dystopo.app.settings.Line
import io.github.jasondorjeshort.dystopo.app.settings.Muted
import io.github.jasondorjeshort.dystopo.app.settings.Option
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import io.github.jasondorjeshort.dystopo.app.objectStateOf

/**
 * T145: Settings › About and advanced › Report a problem, on every build. Lists the kept reports ([Reports], newest
 * first, read on a worker when the page opens and after a change); a tap shows one exactly as it would be sent
 * ([Report.shown], scrubbed), with the privacy notice above **Open GitHub issue**, which puts that text on the
 * clipboard and then opens the prefilled issue page ([IssueLink]) in the browser, and **Delete**. Nothing is sent by the
 * app: the tester reads the page, signs in and submits. No email option (the crash-report survey: it needs a mailbox and
 * sends unseen through a third-party mail app). T302: **Report recent stats** shows the phone's recent figures ([RecentStats]:
 * the recent cold starts' step times beside the app's limits, the tile store, the offline areas, memory) the same way, made
 * when it is opened; it has no Delete (it replaced T228's Report the last start). T258: below them, **Send diagnostics** ([DiagnosticDump])
 * saves the diagnostic dump through the system's save dialog, with the line under it saying what the file holds. T301:
 * after the save the line names the file and its folder, and **Share** and **Open GitHub issue** take it on ([DiagnosticDump.share],
 * [DiagnosticDump.openIssue]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportRow() {
    val context = LocalContext.current
    val selected = ReportUi.selected
    LaunchedEffect(ReportUi.revision, selected) {
        val loaded = withContext(Dispatchers.IO) { ReportUi.load(selected) }
        ReportUi.items = loaded.items
        ReportUi.open = loaded.open
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicText("Report a problem", style = TextStyle(color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold))
        BasicText(INTRO, style = TextStyle(color = Muted, fontSize = 11.sp))
        val items = ReportUi.items
        when {
            items == null -> BasicText("Reading…", style = TextStyle(color = Muted, fontSize = 13.sp))
            items.isEmpty() -> BasicText(NONE, style = TextStyle(color = Ink, fontSize = 13.sp))
            else -> FlowRow(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (it in items) Option(it.label, it.id == selected) {
                    ReportUi.message = null
                    ReportUi.selected = if (it.id == selected) null else it.id
                }
            }
        }
        FlowRow(Modifier.padding(top = 2.dp)) {
            Option(RECENT_STATS, selected == RecentStats.ID) {
                ReportUi.message = null
                ReportUi.selected = if (selected == RecentStats.ID) null else RecentStats.ID
            }
        }
        val open = ReportUi.open?.takeIf { it.id == selected }
        if (open != null) {
            Box(
                Modifier.padding(top = 6.dp).fillMaxWidth().heightIn(max = 320.dp)
                    .background(Color.White, RoundedCornerShape(6.dp)).border(1.dp, Line, RoundedCornerShape(6.dp))
                    .verticalScroll(rememberScrollState()).padding(8.dp),
            ) {
                BasicText(open.text, style = TextStyle(color = Ink, fontSize = 11.sp, fontFamily = FontFamily.Monospace))
            }
            BasicText(if (open.stats) NOTICE_STATS else if (open.startup) "$NOTICE $NOTICE_STARTUP" else NOTICE, Modifier.padding(top = 6.dp), style = TextStyle(color = Ink, fontSize = 12.sp))
            FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Option(OPEN_ISSUE, false) { ReportUi.message = openIssue(context, open) }
                if (!open.stats) Option(DELETE, false) {
                    val id = open.id
                    ReportUi.selected = null
                    ReportUi.message = null
                    thread(name = "report-delete") { Reports.delete(id); ReportUi.changed() }
                }
            }
        }
        ReportUi.message?.let { BasicText(it, style = TextStyle(color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)) }
        // T258: the second action, the diagnostic dump, saved through the system's dialog.
        BasicText(DUMP_TEXT, Modifier.padding(top = 10.dp), style = TextStyle(color = Muted, fontSize = 11.sp))
        FlowRow(Modifier.padding(top = 2.dp)) {
            Option(DUMP_TITLE, false) { ReportUi.dumpAction = null; DiagnosticDump.save(ReportUi::sayDump, ReportUi::dumpReady) }
        }
        ReportUi.dumpMessage?.let { BasicText(it, style = TextStyle(color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)) }
        // T301: after the save, the file goes on by the share sheet or into an issue.
        ReportUi.dumpSaved?.let { saved ->
            BasicText(DUMP_ISSUE_NOTICE, Modifier.padding(top = 4.dp), style = TextStyle(color = Ink, fontSize = 12.sp))
            FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Option(DUMP_SHARE, false) { ReportUi.dumpAction = DiagnosticDump.share(context, saved) }
                Option(OPEN_ISSUE, false) { ReportUi.dumpAction = DiagnosticDump.openIssue(context, saved) }
            }
            ReportUi.dumpAction?.let { BasicText(it, style = TextStyle(color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)) }
        }
    }
}

/** Open GitHub issue (main thread): what the issue body lacks on the clipboard first (nothing when it is complete), then the link in the browser. Returns the line shown under the buttons. */
fun openIssue(context: Context, open: ReportUi.Open): String {
    val clip = open.link.clipboard
    ReportUi.copied = clip
    if (clip != null) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(CLIP_LABEL, clip))
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) Toast.makeText(context, COPIED_TOAST, Toast.LENGTH_SHORT).show()
    }
    ReportUi.lastLink = open.link
    return try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(open.link.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        when {
            open.link.titleOnly -> AFTER_OPEN_TITLE_ONLY
            clip == null -> AFTER_OPEN_COMPLETE
            open.stats -> AFTER_OPEN_STATS
            else -> AFTER_OPEN
        }
    } catch (_: ActivityNotFoundException) {
        NO_BROWSER
    }
}

/** T145: the row's state (Compose state, made and written on the main thread; the routes go through `onMain`). */
object ReportUi {
    /** One report in the list: its id, the chip's label and the line the route reports. */
    data class Item(val id: String, val label: String, val kind: String, val atMs: Long, val headline: String?)

    /** The report on show: its scrubbed text and the link made from it; [stats]: T302's Report recent stats. */
    data class Open(val id: String, val text: String, val link: IssueLink.Link, val startup: Boolean, val stats: Boolean = false)

    /** What the row reads on a worker: the list and the report on show. */
    data class Loaded(val items: List<Item>, val open: Open?)

    var selected by objectStateOf<String?>(null)
    var revision by objectStateOf(0)
    var items by objectStateOf<List<Item>?>(null)
    var open by objectStateOf<Open?>(null)
    var message by objectStateOf<String?>(null)
    /** T258: the line under Send diagnostics. */
    var dumpMessage by objectStateOf<String?>(null)

    /** T258: Send diagnostics' line, from any thread. */
    fun sayDump(line: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post { dumpMessage = line }
    }

    /** T301: the dump the dialog saved (Share and Open GitHub issue show under it), and the line after one of them. */
    var dumpSaved by objectStateOf<DiagnosticDump.Saved?>(null)
    var dumpAction by objectStateOf<String?>(null)

    /** T301: [DiagnosticDump.save]'s answer, from any thread: null when a new dump starts, the saved one after the save. */
    fun dumpReady(s: DiagnosticDump.Saved?) {
        android.os.Handler(android.os.Looper.getMainLooper()).post { dumpSaved = s; if (s == null) dumpAction = null }
    }

    /** The text Open GitHub issue last put on the clipboard, and the link it opened (for the routes). */
    @Volatile var copied: String? = null
    @Volatile var lastLink: IssueLink.Link? = null

    /** A report was written or deleted off the main thread: the row reads the list again. */
    fun changed() {
        android.os.Handler(android.os.Looper.getMainLooper()).post { revision++ }
    }

    /** The list and the [selected] report's text and link (a worker thread: lists the folders [Reports.known] reads). */
    fun load(selected: String?): Loaded {
        io.github.jasondorjeshort.dystopo.app.StartupTrace.flushForRead() // T228: the start in progress, so a freeze a moment ago is here
        val reports = Reports.all()
        val items = reports.map { Item(it.id, label(it), it.kind, it.atMs, it.headline) }
        val open = selected?.let { id -> reports.firstOrNull { it.id == id } ?: Reports.get(id) }?.let { prepare(it) }
        return Loaded(items, open)
    }

    fun prepare(r: Report): Open {
        val known = Reports.known()
        return Open(r.id, r.shown(known), IssueLink.build(r, known), r.isStartup, r.isStats)
    }

    fun label(r: Report): String = r.kindLabel + ", " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(r.atMs))
}

const val INTRO = "Crashes, freezes and closes of the app on this phone, the last five kept, and the last three freezes at startup. Tap one to read it. Nothing leaves the phone unless you open an issue."
const val NONE = "No problems recorded."
const val NOTICE = "This report will be posted publicly on GitHub under your account. It contains the app version, your phone model, " +
    "your Android version and the error details. Locations, place names and map names have been removed. It does not contain " +
    "your maps, tracks or searches. Read it before you submit; nothing is sent until you do."
const val NOTICE_STARTUP = "A startup report also lists how long each step of the start took, where the app was waiting, the recent starts' times, " +
    "the phone's free memory, temperature state and battery saver, and how many offline maps you have and their total size, without their names."
/** T302: the row's button for [RecentStats] (the owner's words, 2026-11-14) and its notice, in place of the newest start's. */
const val RECENT_STATS = "Report recent stats"
const val NOTICE_STATS = "This report will be posted publicly on GitHub under your account. It contains the app version, your phone model " +
    "and Android version, how long each step of the recent starts took beside the limits the app is tested against, how many map tiles " +
    "are stored and their size, how the tile store last moved, how many offline maps you have and their state, and the app's memory use. " +
    "It does not contain your maps' or areas' names, your tracks, searches or locations. Read it before you submit; nothing is sent until you do."
const val AFTER_OPEN_STATS = "The rest of the report is on your clipboard; paste it below."
const val OPEN_ISSUE = "Open GitHub issue"
const val DELETE = "Delete"
const val CLIP_LABEL = "Dystopo problem report"
const val COPIED_TOAST = "Report copied"
const val AFTER_OPEN = "The rest of the stack trace is on your clipboard; paste it below."
const val AFTER_OPEN_COMPLETE = "The issue is complete; press Submit."
const val AFTER_OPEN_TITLE_ONLY = "The report is too long for the link; it is on your clipboard: paste it into the issue."
const val NO_BROWSER = "No browser to open the issue in; the report is on your clipboard."
