package io.github.jasondorjeshort.dystopo.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jasondorjeshort.dystopo.app.controls.ViewSwitch
import io.github.jasondorjeshort.dystopo.app.firstrun.Screens
import io.github.jasondorjeshort.dystopo.app.settings.GroupList
import io.github.jasondorjeshort.dystopo.app.settings.GroupPage
import io.github.jasondorjeshort.dystopo.app.settings.HeaderLink
import io.github.jasondorjeshort.dystopo.app.settings.Ink
import io.github.jasondorjeshort.dystopo.app.settings.Line
import io.github.jasondorjeshort.dystopo.app.settings.Muted
import io.github.jasondorjeshort.dystopo.app.settings.Option
import io.github.jasondorjeshort.dystopo.app.settings.Paper
import io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup
import io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout
import io.github.jasondorjeshort.dystopo.horizon.SkyView
import kotlin.concurrent.thread

/**
 * Whether Settings is open (the gear on each view, or `POST /settings/ui?open=1` and `POST /settings/open` in debug builds),
 * T103: which group's page it shows; T470: the view it was opened from ([origin]) and whether it waits behind a screen it
 * opened ([behind]).
 */
object SettingsUi {
    private var shown by objectStateOf(false)

    /**
     * Open or closed; closing forgets the page, so the gear opens on its first page again. T470: opening records the view in
     * front as [origin] (closing shows that view again: Settings is drawn over it and leaves it as it was).
     */
    var visible: Boolean
        get() = shown
        set(v) {
            if (v && !shown && !behind) origin = ViewSwitch.showing
            if (!v) {
                group = null
                pageFromList = false
            }
            behind = false
            shown = v
        }

    /** T103: the open group's page, or null for the list of groups (two panes: null shows [SettingsLayout.SERVER_GROUP]). */
    var group by objectStateOf<SettingsGroup?>(null)

    /** T470: the view Settings was opened from (Back and Close show it again); the map until opened. */
    var origin by objectStateOf(SkyView.MAP)
        private set

    /**
     * T470: a screen Settings opened ([leave]: Storage, Offline maps, Sync status, Share) is in front and Settings waits
     * behind it: Back on that screen returns to Settings ([returnFromScreen]); closed another way, Settings stays closed.
     */
    var behind by objectStateOf(false)
        private set

    /** T470: the page was opened from the list (one pane), so Back goes to the list first; opened on a page, Back closes. */
    private var pageFromList = false

    /** T103: whether the last frame showed the list and a page side by side (a window at least [TWO_PANE_MIN_WIDTH] wide). */
    @Volatile var twoPane: Boolean? = null
        internal set

    /** T103: opens Settings on [group]'s page (null: the list); T470: from [from], the view in front. Main thread. */
    fun open(group: SettingsGroup?, from: SkyView = ViewSwitch.showing) {
        this.group = group
        pageFromList = false
        origin = from
        behind = false
        shown = true
    }

    /** T470: the gear on [view]: Settings on the page that holds that view's rows ([SettingsOrigin.pageFor]). Main thread. */
    fun openFrom(view: SkyView) = open(SettingsOrigin.pageFor(view), view)

    /** T470: a tap on a group in the list (null: back to the list). */
    internal fun showPage(g: SettingsGroup?) {
        group = g
        pageFromList = g != null
    }

    /** T470: Back on the screen: from a page reached from the list to the list (one pane), else closed, showing [origin]. */
    internal fun back(wide: Boolean) {
        if (group != null && !wide && pageFromList) showPage(null) else visible = false
    }

    /**
     * T470: hides Settings for a screen it opens ([open] shows it); Back on that screen returns here, on the same page.
     * [toMap]: the screen is the map's (Offline maps), so an open sky view is closed first and the map becomes the origin.
     */
    internal fun leave(toMap: Boolean = false, open: () -> Unit) {
        if (toMap) showMap()
        shown = false
        behind = true
        open()
    }

    /** T470: closes Settings and puts the map in front (an act whose result shows on the map: the viewshed, a catalog). */
    fun closeToMap() {
        visible = false
        showMap()
    }

    private fun showMap() {
        if (ViewSwitch.showing != SkyView.MAP) ViewSwitch.select(SkyView.MAP)
        origin = SkyView.MAP
    }

    /** T470: Back on a screen Settings opened: Settings comes back (true), or false when none waits. Main thread. */
    fun returnFromScreen(): Boolean {
        if (!behind) return false
        behind = false
        shown = true
        return true
    }

    /** T470: Settings no longer waits (the screen it opened was closed another way than Back). */
    internal fun forgetBehind() {
        behind = false
        group = null
        pageFromList = false
    }

    /** Bumped after a change is applied, so the screen re-reads [AppSettings]. Main thread: [bump] from any other. */
    var revision by objectStateOf(0)

    /**
     * T431 (ADR 0078 §4): [revision] + 1, on the main thread: at once there, else posted (never waited for, so an apply on a
     * worker never blocks on a busy main thread). Every apply path ends here ([SettingsRoutes.apply]).
     */
    fun bump() {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) revision++
        else android.os.Handler(android.os.Looper.getMainLooper()).post { revision++ }
    }
    var busy by objectStateOf(false)
}

/** T470: pure rules of where Settings opens (`SettingsLayoutTest`). */
object SettingsOrigin {
    /**
     * The page the gear on [view] opens (choice (4), the coordinator's under ADR 0031, for the owner to adjust): from the map
     * the list of groups; from a sky view the page that holds the sky views' rows (Horizon view, Sky plot, Sky range,
     * Panorama steering: Navigation and tracking).
     */
    fun pageFor(view: SkyView): SettingsGroup? = if (view == SkyView.MAP) null else SettingsGroup.NAVIGATION
}

/** T103: from this window width the list of groups and the open page sit side by side (tablets, phones in landscape not). */
private val TWO_PANE_MIN_WIDTH = 720.dp

/**
 * Settings (T470: a screen of its own, the whole window, drawn over whichever view opened it). T103: grouped by theme
 * ([SettingsGroup]: Data and storage, Map options, Units and display, Navigation and tracking, Sync and sharing, About and
 * advanced). It opens on the list of groups (from the map) or on a page (from a sky view, [SettingsOrigin.pageFor]) and a tap
 * opens a group's page; on a wide window the list and the page sit side by side. A list rather than tabs because six tab
 * labels do not fit across a phone at font scale 2.0 (a scrolling tab strip hides most of them), while list rows wrap at any
 * text size. Changes go through the same [SettingsRoutes.apply] as `POST /settings`. Back and Close show the view it was
 * opened from as it was left; a screen it opens returns here on Back ([SettingsUi.behind]).
 */
@Composable
fun SettingsScreen() {
    WatchBehind()
    if (!SettingsUi.visible) return
    @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision // recompose after apply
    val group = SettingsUi.group

    fun change(parsed: SettingsRoutes.Parsed.Ok) {
        if (SettingsUi.busy) return
        SettingsUi.busy = true
        thread(name = "dystopo-settings-ui") {
            try {
                SettingsRoutes(DystopoApp.instance).apply(parsed)
            } finally {
                SettingsUi.busy = false
                SettingsUi.bump() // T431: on the main thread (apply bumps too)
            }
        }
    }

    // Dark status-bar icons on the paper, also over a sky view that set light ones for its night paper.
    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.context as? android.app.Activity)?.window
        val bars = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val was = bars?.isAppearanceLightStatusBars
        bars?.isAppearanceLightStatusBars = true
        onDispose { if (was != null) bars.isAppearanceLightStatusBars = was }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Paper)
            .pointerInput(Unit) { detectTapGestures { } } // T226: a tap on its paper stays out of whatever lies under it
            .testTag("settingsScreen"),
    ) {
        val wide = maxWidth >= TWO_PANE_MIN_WIDTH
        SideEffect { SettingsUi.twoPane = wide }
        // Back: from a page reached from the list to the list (one pane), else closes, showing the view it was opened from.
        BackHandler { SettingsUi.back(wide) }
        Column(
            Modifier.align(Alignment.TopCenter).widthIn(max = 960.dp).fillMaxWidth().fillMaxHeight()
                .statusBarsPadding().navigationBarsPadding().displayCutoutPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (group != null && !wide) {
                    HeaderLink("‹ " + Screens.SETTINGS, Modifier.weight(1f)) { SettingsUi.showPage(null) }
                } else {
                    BasicText(Screens.SETTINGS, Modifier.weight(1f), style = TextStyle(color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold))
                }
                if (SettingsUi.busy) BasicText("applying...", Modifier.padding(end = 12.dp), style = TextStyle(color = Muted, fontSize = 12.sp))
                Option("Close", false) { SettingsUi.visible = false }
            }
            if (wide) {
                val shown = group ?: SettingsLayout.SERVER_GROUP
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.width(300.dp).verticalScroll(rememberScrollState())) {
                        GroupList(shown) { SettingsUi.showPage(it) }
                    }
                    Column(Modifier.weight(1f)) { key(shown) { Page(shown, ::change) } }
                }
            } else if (group != null) {
                Column(Modifier.weight(1f)) { key(group) { Page(group, ::change) } }
            } else {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    GroupList(null) { SettingsUi.showPage(it) }
                }
            }
        }
    }
}

/**
 * T470: while Settings waits behind a screen it opened, that screen closed another way than Back (its Close, an act that shows
 * the map) leaves Settings closed: the wait is forgotten once no such screen is open.
 */
@Composable
private fun WatchBehind() {
    if (!SettingsUi.behind) return
    val open = io.github.jasondorjeshort.dystopo.app.storage.StorageUi.visible ||
        io.github.jasondorjeshort.dystopo.app.sync.SyncUi.visible ||
        io.github.jasondorjeshort.dystopo.app.share.ShareUi.visible ||
        io.github.jasondorjeshort.dystopo.app.share.ScanUi.visible ||
        io.github.jasondorjeshort.dystopo.app.areas.Areas.screenOpen
    LaunchedEffect(open) { if (!open && SettingsUi.behind && !SettingsUi.visible) SettingsUi.forgetBehind() }
}

/** A group's title and its rows, scrolling under the screen's header. */
@Composable
private fun Page(group: SettingsGroup, change: (SettingsRoutes.Parsed.Ok) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BasicText(group.title, style = TextStyle(color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold))
        GroupPage(group, change)
    }
}

/** T470: the gear's size: about the height of the map's chips (Compose gives a clickable a 48 dp touch area). */
val SETTINGS_GEAR_SIZE: Dp = 40.dp

/**
 * T470: the gear that opens Settings, on each of the four views (the map's top-right row, and beside the sky views' own
 * buttons), content description [Screens.SETTINGS]: a round plate in the view's colours with a cog drawn on it. A tap opens
 * Settings from [view] ([SettingsUi.openFrom]).
 */
@Composable
fun SettingsGear(view: SkyView, modifier: Modifier = Modifier, ink: Color = Ink, plate: Color = Color(0xEEFFFCF5), edge: Color = Line) {
    Box(
        modifier.size(SETTINGS_GEAR_SIZE)
            .background(plate, CircleShape).border(1.dp, edge, CircleShape)
            .clickable(role = Role.Button) { SettingsUi.openFrom(view) }
            .semantics { contentDescription = Screens.SETTINGS }
            .testTag("settingsGear"),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(22.dp)) { drawGear(ink, plate.copy(alpha = 1f)) }
    }
}

/** A cog of eight teeth with a hole, filling the canvas. */
private fun DrawScope.drawGear(ink: Color, hole: Color) {
    val c = Offset(size.width / 2, size.height / 2)
    val r = size.minDimension / 2
    val tooth = Size(r * 0.42f, r * 0.5f)
    for (i in 0 until 8) {
        rotate(i * 45f, c) {
            drawRect(ink, Offset(c.x - tooth.width / 2, c.y - r), tooth)
        }
    }
    drawCircle(ink, r * 0.72f, c)
    drawCircle(hole, r * 0.3f, c)
}
