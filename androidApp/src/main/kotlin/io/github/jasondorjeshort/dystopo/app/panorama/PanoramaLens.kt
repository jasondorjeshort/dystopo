package io.github.jasondorjeshort.dystopo.app.panorama

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable // T500
import androidx.compose.ui.semantics.contentDescription // T500
import androidx.compose.ui.semantics.semantics // T500
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.jasondorjeshort.dystopo.app.camera.CameraBackdrop
import io.github.jasondorjeshort.dystopo.app.camera.CameraPermission
import io.github.jasondorjeshort.dystopo.horizon.PanoramaAim
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.jasondorjeshort.dystopo.app.gnss.GnssPalette
import io.github.jasondorjeshort.dystopo.app.horizon.LayerToggles
import io.github.jasondorjeshort.dystopo.horizon.HorizonLayer
import io.github.jasondorjeshort.dystopo.horizon.HorizonLayers
import io.github.jasondorjeshort.dystopo.horizon.OffViewArrow
import io.github.jasondorjeshort.dystopo.horizon.PanoramaOverlays
import io.github.jasondorjeshort.dystopo.horizon.PanoramaOverlays.Item
import io.github.jasondorjeshort.dystopo.horizon.RimBox
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * T351: the Panorama's overlays on a plot [plotW] by [plotH], each [slots]' content placed where [PanoramaOverlays]' rule
 * puts it: each plate is asked its size for the width it may take (its intrinsic width and height, so a line wraps at
 * large text), the rule places them, and each is laid out in its box. The boxes go to [PanoramaUi.overlays] (the scene's
 * names keep off them; the waiting line and a flight's card stand in its free band). [switchBox] is the view switch's box
 * on the plot (px), [arrow] the edge arrow's point (its plate is the [Item.ARROW] slot).
 */
@Composable
internal fun LensOverlays(plotW: Dp, plotH: Dp, switchBox: RimBox?, arrow: OffViewArrow?, slots: Map<Item, @Composable () -> Unit>, zoom: Boolean = true) {
    val density = LocalDensity.current
    SubcomposeLayout(Modifier.size(plotW, plotH).testTag("panoramaOverlays")) { c ->
        val w = c.maxWidth.toDouble()
        val h = c.maxHeight.toDouble()
        val ms = slots.mapValues { (k, content) -> subcompose(k) { Box { content() } }.first() }
        fun plate(k: Item): PanoramaOverlays.Plate? = ms[k]?.let { m ->
            PanoramaOverlays.Plate { maxW ->
                val width = min(m.maxIntrinsicWidth(Constraints.Infinity).toDouble(), maxW)
                PanoramaOverlays.Size(width, m.maxIntrinsicHeight(ceil(width).toInt().coerceAtLeast(1)).toDouble())
            }
        }
        val layers = plate(Item.LAYERS) ?: PanoramaOverlays.Plate { PanoramaOverlays.Size(0.0, 0.0) }
        val list = plate(Item.LIST) ?: PanoramaOverlays.Plate { PanoramaOverlays.Size(0.0, 0.0) }
        val input = PanoramaOverlays.Input(
            w, h, density.density.toDouble(), switchBox, layers, list,
            followWidth = ms[Item.FOLLOW]?.maxIntrinsicWidth(Constraints.Infinity)?.toDouble(),
            place = plate(Item.PLACE), picked = plate(Item.PICKED), hint = plate(Item.HINT),
            credit = plate(Item.CREDIT), correction = plate(Item.CORRECTION),
            arrow = arrow?.let { a -> plate(Item.ARROW)?.let { PanoramaOverlays.Arrow(a.side, a.x, a.y, it) } },
            settings = plate(Item.SETTINGS), // T470: the gear
            cameraWidth = ms[Item.CAMERA]?.maxIntrinsicWidth(Constraints.Infinity)?.toDouble(), zoom = zoom, cameraLine = plate(Item.CAMERA_LINE), // T497
            oneX = zoom && ms.containsKey(Item.ONE_X), // T500: "1x" beside Zoom in
        )
        val l = PanoramaOverlays.place(input)
        if (PanoramaUi.overlays != l) PanoramaUi.overlays = l
        val placed = ms.mapNotNull { (k, m) ->
            l[k]?.let { b ->
                val bw = (b.right - b.left).roundToInt().coerceAtLeast(0)
                val bh = (b.bottom - b.top).roundToInt().coerceAtLeast(0)
                m.measure(Constraints.fixed(bw, bh)) to b
            }
        }
        layout(c.maxWidth, c.maxHeight) { for ((p, b) in placed) p.place(b.left.roundToInt(), b.top.roundToInt()) }
    }
}

/**
 * T351: the layers' panel the Layers button opens (the survey: the layers behind one control): the view's heading with its
 * help ([heading]) and "Show:" with the Horizon view's toggles (Peaks, Sun, Satellites, and Flights while Flight tracking
 * is on; the same synced settings; at a chosen point Satellites and Flights disabled with the sentence why), under the
 * Layers button at the right, at most 360 dp wide; it scrolls when the window is short. T515: under the toggles, Peak names
 * ([io.github.jasondorjeshort.dystopo.app.horizon.NamesLevelToggle], [namesLevel]; muted while Peaks is off). A tap outside it, Back or the
 * Layers button closes it; the lens does not turn while it is open.
 */
@Composable
internal fun LayersPanel(
    layers: HorizonLayers, buttons: List<HorizonLayer>, disabled: Set<HorizonLayer>, moved: Boolean, pal: GnssPalette,
    plotW: Dp, plotH: Dp, namesLevel: io.github.jasondorjeshort.dystopo.horizon.NameLevel = io.github.jasondorjeshort.dystopo.horizon.NameLevel.DEFAULT,
    water: @Composable () -> Unit = {}, waterLine: @Composable () -> Unit = {}, // T548: the Water button in the toggles' row, its line under them
    heading: @Composable () -> Unit,
) {
    val o = PanoramaUi.overlays ?: return
    val density = LocalDensity.current
    val button = o[Item.LAYERS] ?: return
    val gap = PanoramaOverlays.GAP_DP * density.density
    val margin = PanoramaOverlays.MARGIN_DP * density.density
    val top = button.bottom + gap
    val bottom = (o[Item.SWITCH]?.top ?: (with(density) { plotH.toPx() }.toDouble())) - gap
    val width = minOf(plotW - (2 * PanoramaOverlays.MARGIN_DP).dp, 360.dp)
    Box(Modifier.size(plotW, plotH)) {
        // Outside the panel a tap closes it (and does nothing else).
        Box(Modifier.fillMaxSize().testTag("panoramaLayersOutside").pointerInput(Unit) { detectTapGestures { PanoramaUi.layersOpen = false } })
        val x = with(density) { (plotW.toPx() - margin).toFloat() - width.toPx() }
        Column(
            Modifier.offset { IntOffset(x.roundToInt(), top.roundToInt()) }.width(width)
                .heightIn(max = with(density) { (bottom - top).coerceAtLeast(48.0 * density.density).toFloat().toDp() })
                .testTag("panoramaLayers")
                .onGloballyPositioned { c ->
                    val at = c.positionInRoot()
                    PanoramaUi.layersPx = listOf(at.x, at.y, at.x + c.size.width, at.y + c.size.height).map { Math.round(it) }
                }
                .background(pal.card, RoundedCornerShape(12.dp)).border(1.dp, pal.line, RoundedCornerShape(12.dp))
                .pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
        ) {
            heading()
            Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    LayerToggles(layers, buttons, disabled, moved, pal, extra = water)
                    waterLine() // T548
                    io.github.jasondorjeshort.dystopo.app.horizon.NamesLevelToggle(namesLevel, layers.peaks, pal) // T515: Peak names, under the toggles
                }
            }
        }
    }
}

// T497
/** The camera's line in the upper left column: the sentence before the system's dialog, the blocked line, the frozen frame's. */
internal enum class CameraLineKind { ASK, BLOCKED, FROZEN }

/**
 * T497 (ADR 0083 pass 1): the Panorama's camera for one frame: [showing] (following, the backdrop on, the permission granted
 * or a still in its place: the camera's look and its fitted field of view), [live] (bound: also the top view and the
 * activity started, ADR 0071), [line] the camera's line, [toggle] the Camera switch's tap, [ask], [dismiss] and
 * [openSettings] the line's buttons, [fallbackDeg] the fallback's angle when the field of view is assumed.
 */
internal class CameraFrame(
    val showing: Boolean, val live: Boolean, val line: CameraLineKind?, val fallbackDeg: Double?,
    val toggle: () -> Unit, val ask: () -> Unit, val dismiss: () -> Unit, val openSettings: () -> Unit,
)

/** T497: the camera's state the debug routes read and the freeze. */
internal object PanoramaCamera {
    /** What the last frame decided (`GET /panorama` `backdrop`). */
    @Volatile var showing = false
    @Volatile var live = false
    @Volatile var why: String? = null
    @Volatile var buttonPx: List<Int>? = null
    @Volatile var linePx: List<Int>? = null

    /** The line asked for by a tap (the sentence, or the blocked line); the frozen line follows the freeze. */
    var line by io.github.jasondorjeshort.dystopo.app.objectStateOf<CameraLineKind?>(null)

    /** The screens drawn over the Panorama while open (ADR 0071's top view), by name, or null when none is. */
    fun covering(): String? = when {
        io.github.jasondorjeshort.dystopo.app.SettingsUi.visible -> "settings"
        io.github.jasondorjeshort.dystopo.app.share.ScanUi.visible -> "scanner"
        io.github.jasondorjeshort.dystopo.app.share.ShareUi.visible -> "share"
        io.github.jasondorjeshort.dystopo.app.storage.StorageUi.visible -> "storage"
        io.github.jasondorjeshort.dystopo.app.sync.SyncUi.visible -> "sync"
        io.github.jasondorjeshort.dystopo.app.packs.PacksUi.visible -> "offlineMaps"
        io.github.jasondorjeshort.dystopo.app.readout.Glance.open -> "glance"
        else -> null
    }

    /** Holds the frame and the raw attitude of this instant, or lets them go (main thread; ADR 0083 pass 1). */
    fun freeze(on: Boolean) {
        CameraBackdrop.hold(on)
        PanoramaFollow.freeze(on)
    }

    /**
     * The aim's field of view to the camera's ([fov], the box's angle, null when the camera is not showing): set while it
     * shows; when it no longer does, an angle past the zoom's limit comes back to it (main thread).
     */
    fun fitAim(fov: Double?) {
        val a = PanoramaUi.aim ?: return
        val want = fov?.coerceIn(PanoramaAim.MIN_FOV_DEG, PanoramaAim.CAMERA_MAX_FOV_DEG)
            ?: a.fovDeg.takeIf { it > PanoramaAim.MAX_FOV_DEG }?.let { PanoramaAim.MAX_FOV_DEG } ?: return
        if (kotlin.math.abs(a.fovDeg - want) > 1e-6) PanoramaUi.aim = a.copy(fovDeg = want)
    }
}

private fun android.content.Context.activity(): android.app.Activity? {
    var c: android.content.Context? = this
    while (c is android.content.ContextWrapper) {
        if (c is android.app.Activity) return c
        c = c.baseContext
    }
    return null
}

/**
 * T497: the camera's state for this frame ([CameraFrame]) on a Panorama that [following] the phone, its activity [started]:
 * the permission read again on each start and each answer; the Camera switch's tap turns the backdrop off, or on when the
 * permission is granted, else shows the sentence before the system's dialog (unasked or refused once: a refusal leaves the
 * switch off and a later tap asks again) or the blocked line with "Open settings" (refused for good). The freeze is let go
 * when the camera stops showing.
 */
@Composable
internal fun panoramaCamera(following: Boolean, started: Boolean): CameraFrame {
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = context.activity()
    var answers by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val permission = androidx.compose.runtime.remember(answers, started, CameraBackdrop.on) { CameraPermission.state(context, activity) }
    val ask = CameraPermission.rememberAsk(context) { ok ->
        answers++
        PanoramaCamera.line = null
        CameraBackdrop.on = ok // refused: the switch returns to off (ADR 0083 item 7)
    }
    val still = CameraBackdrop.still
    val showing = following && CameraBackdrop.on && (still != null || permission == CameraPermission.State.GRANTED)
    val covering = PanoramaCamera.covering()
    val live = showing && still == null && covering == null && started
    PanoramaCamera.showing = showing
    PanoramaCamera.live = live
    PanoramaCamera.why = when {
        !following -> "not following the phone (the Camera switch shows only while the view follows the phone)"
        still == null && permission == CameraPermission.State.BLOCKED -> "camera permission blocked: ${CameraPermission.grantLine(context)}"
        !CameraBackdrop.on -> "the backdrop is off"
        still == null && permission != CameraPermission.State.GRANTED -> "camera permission ${permission.key}"
        still != null -> null
        covering != null -> "the Panorama is not the top view ($covering over it)"
        !started -> "the activity is stopped"
        else -> null
    }
    androidx.compose.runtime.DisposableEffect(showing) {
        onDispose { if (CameraBackdrop.frozen) PanoramaCamera.freeze(false) }
    }
    if (!following && PanoramaCamera.line != null) androidx.compose.runtime.SideEffect { PanoramaCamera.line = null }
    val fov = if (showing) CameraBackdrop.fov() else null
    val fallback = fov?.takeIf { it.source == io.github.jasondorjeshort.dystopo.horizon.CameraLens.Source.FALLBACK }
        ?.let { io.github.jasondorjeshort.dystopo.horizon.CameraLens.FALLBACK_LONG_DEG }
    val line = PanoramaCamera.line ?: if (showing && CameraBackdrop.frozen) CameraLineKind.FROZEN else null
    return CameraFrame(
        showing, live, line, fallback,
        toggle = {
            answers++
            when {
                showing || CameraBackdrop.on && still != null -> {
                    CameraBackdrop.on = false
                    CameraBackdrop.still = null
                    PanoramaCamera.line = null
                }
                else -> when (CameraPermission.state(context, activity)) {
                    CameraPermission.State.GRANTED -> { CameraBackdrop.on = true; PanoramaCamera.line = null }
                    CameraPermission.State.BLOCKED -> PanoramaCamera.line = if (PanoramaCamera.line == CameraLineKind.BLOCKED) null else CameraLineKind.BLOCKED
                    else -> PanoramaCamera.line = if (PanoramaCamera.line == CameraLineKind.ASK) null else CameraLineKind.ASK
                }
            }
        },
        ask = { PanoramaCamera.line = null; ask() },
        dismiss = { PanoramaCamera.line = null; CameraBackdrop.on = false },
        openSettings = { PanoramaCamera.line = null; runCatching { context.startActivity(CameraPermission.settingsIntent(context)) } },
    )
}

/**
 * T497 (ADR 0083 item 5): "Camera", a switch under Follow phone shown only while following, drawn filled in the link colour
 * while the camera shows; 48 dp tall, as wide as its label, upright at any roll.
 */
@Composable
internal fun CameraButton(on: Boolean, pal: GnssPalette, toggle: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.heightIn(min = PanoramaOverlays.BUTTON_DP.dp)
            .testTag("panoramaCamera")
            .onGloballyPositioned { c ->
                val at = c.positionInRoot()
                PanoramaCamera.buttonPx = listOf(at.x, at.y, at.x + c.size.width, at.y + c.size.height).map { Math.round(it) }
            }
            .background(if (on) pal.link else pal.card.copy(alpha = 0.9f), shape).border(1.dp, if (on) pal.link else pal.line, shape)
            .toggleable(value = on, role = Role.Switch) { toggle() }
            .padding(horizontal = 12.dp),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        BasicText(
            PanoramaStrings.CAMERA, maxLines = 1, softWrap = false,
            style = TextStyle(color = if (on) pal.card else pal.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium),
        )
    }
}

/**
 * T497: the camera's line in the upper left column, on a plate: the sentence before the system's dialog with "Continue" and
 * "Not now" (ADR 0083 item 7); the blocked line with "Open settings" and "Not now"; or the frozen frame's line.
 */
@Composable
internal fun CameraLine(kind: CameraLineKind, pal: GnssPalette, cam: CameraFrame) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.testTag("panoramaCameraLine")
            .onGloballyPositioned { c ->
                val at = c.positionInRoot()
                PanoramaCamera.linePx = listOf(at.x, at.y, at.x + c.size.width, at.y + c.size.height).map { Math.round(it) }
            }
            .background(pal.card.copy(alpha = 0.94f), shape).border(1.dp, pal.line, shape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp),
    ) {
        val text = when (kind) {
            CameraLineKind.ASK -> CameraPermission.SENTENCE
            CameraLineKind.BLOCKED -> CameraPermission.BLOCKED_LINE
            CameraLineKind.FROZEN -> PanoramaStrings.frozenLine(cam.fallbackDeg)
        }
        BasicText(text, style = TextStyle(color = pal.ink, fontSize = 13.sp))
        if (kind != CameraLineKind.FROZEN) {
            androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                if (kind == CameraLineKind.ASK) io.github.jasondorjeshort.dystopo.app.gnss.Button(CameraPermission.CONTINUE, pal, filled = true) { cam.ask() }
                else io.github.jasondorjeshort.dystopo.app.gnss.Button(CameraPermission.OPEN_SETTINGS, pal, filled = true) { cam.openSettings() }
                io.github.jasondorjeshort.dystopo.app.gnss.Button(CameraPermission.NOT_NOW, pal) { cam.dismiss() }
            }
        }
    }
}
// end T497

// T500
/**
 * T500 (ADR 0083 pass 0; idea 2026-12-05, its Plan): "1x", the Panorama zoomed to the main camera's arc across the display
 * as the phone is held now ([CameraLens.arc]: the first back camera the camera manager lists, its own aspect, the axis
 * across the display; the 65-degree fallback when its keys say nothing), held to the zoom's limits (10 to 100). The press
 * changes the field of view about the centre as the zoom buttons do (a pinch: in Drag the direction at the centre stays; in
 * Follow only the field of view changes). It stands beside the zoom buttons and leaves with them while the camera is on
 * (ADR 0083 item 6). Reading the characteristics opens no camera.
 */
internal object PanoramaOneX {
    const val LABEL = "1x"

    /** The spoken label: the visible "1x" first (a11y: the name holds the text shown). */
    const val SPOKEN = "1x, zoom to the camera's view"

    @Volatile var buttonPx: List<Int>? = null
    @Volatile var presses = 0
    @Volatile var last: Map<String, Any?>? = null

    /** The display's rotation from its natural orientation, degrees (0, 90, 180, 270). */
    fun displayRotationDeg(): Int = runCatching {
        val dm = io.github.jasondorjeshort.dystopo.app.DystopoApp.instance.getSystemService(android.content.Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
        (dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.rotation ?: 0) * 90
    }.getOrDefault(0)

    /** The main camera (the first back camera listed) and the arc across the display now. */
    fun arc(context: android.content.Context): Pair<io.github.jasondorjeshort.dystopo.app.camera.CameraCharacteristicsReader.Read?, io.github.jasondorjeshort.dystopo.horizon.CameraLens.Arc> {
        val main = io.github.jasondorjeshort.dystopo.app.camera.CameraCharacteristicsReader.firstBack(context)
            ?.let { io.github.jasondorjeshort.dystopo.app.camera.CameraCharacteristicsReader.read(context, it) }
        return main to io.github.jasondorjeshort.dystopo.horizon.CameraLens.arc(main?.lens, main?.sensorOrientationDeg, displayRotationDeg())
    }

    /** The press (main thread): the aim's field of view to the arc's, about the plot's centre. */
    fun press(context: android.content.Context) {
        val a = PanoramaUi.aim ?: return
        val (main, arc) = arc(context)
        val want = io.github.jasondorjeshort.dystopo.horizon.CameraLens.oneXFovDeg(arc)
        val factor = kotlin.math.tan(Math.toRadians(a.fovDeg / 2)) / kotlin.math.tan(Math.toRadians(want / 2))
        PanoramaUi.steer { aim, (w, h, _) -> aim.pinch(factor, w / 2, h / 2, w, h) }
        presses++
        last = linkedMapOf(
            "cameraId" to main?.id, "beforeDeg" to r2(a.fovDeg), "arcDeg" to r2(arc.acrossDeg), "fovDeg" to PanoramaUi.aim?.fovDeg?.let(::r2),
            "sideways" to arc.sideways, "aspect" to arc.aspect, "source" to arc.source.key,
        )
    }

    private fun r2(v: Double) = Math.round(v * 100) / 100.0

    /**
     * `GET /panorama` `oneX`: whether "1x" stands and its box, the presses and the last; `now`, the arc the button takes
     * (the camera, the display's rotation, upright or sideways, the aspect, the angle across and down, the field it sets,
     * the source); `cameras`, every back camera's figures and its arc for each aspect and axis with its source.
     */
    fun json(context: android.content.Context): Map<String, Any?> {
        val (main, arc) = arc(context)
        val lens = io.github.jasondorjeshort.dystopo.horizon.CameraLens
        val o = PanoramaUi.overlays
        return linkedMapOf(
            "shown" to (o?.get(Item.ONE_X) != null), "buttonPx" to buttonPx.takeIf { o?.get(Item.ONE_X) != null },
            "presses" to presses, "last" to last,
            "now" to linkedMapOf(
                "cameraId" to main?.id, "displayRotationDeg" to displayRotationDeg(), "sideways" to arc.sideways, "aspect" to arc.aspect,
                "acrossDeg" to r2(arc.acrossDeg), "downDeg" to r2(arc.downDeg), "fovDeg" to r2(lens.oneXFovDeg(arc)), "source" to arc.source.key,
            ),
            "fallbackDeg" to lens.FALLBACK_LONG_DEG,
            "cameras" to io.github.jasondorjeshort.dystopo.app.camera.CameraCharacteristicsReader.backs(context).map { c ->
                c.json() + linkedMapOf(
                    "main" to (c.id == main?.id),
                    "arcs" to io.github.jasondorjeshort.dystopo.horizon.CameraLens.Aspect.entries.associate { asp ->
                        // Upright: the display at 0; sideways: at 90 (the arc is the same at 180 and 270).
                        val up = lens.arc(c.lens, c.sensorOrientationDeg, 0, asp)
                        val side = lens.arc(c.lens, c.sensorOrientationDeg, 90, asp)
                        asp.key to linkedMapOf(
                            "upright" to listOf(r2(up.acrossDeg), r2(up.downDeg)), "sideways" to listOf(r2(side.acrossDeg), r2(side.downDeg)),
                            "source" to up.source.key,
                        )
                    },
                    "ownAspect" to lens.ownAspect(c.lens).key,
                )
            },
        )
    }
}

/**
 * T500: "1x", a 48 dp square button beside Zoom in (the overlays' rule places it), drawn as the zoom buttons are; a tap
 * zooms the Panorama to the camera's arc ([PanoramaOneX.press]).
 */
@Composable
internal fun OneXButton(pal: GnssPalette) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.size(PanoramaOverlays.BUTTON_DP.dp)
            .testTag("panoramaOneX")
            .onGloballyPositioned { c ->
                val at = c.positionInRoot()
                PanoramaOneX.buttonPx = listOf(at.x, at.y, at.x + c.size.width, at.y + c.size.height).map { Math.round(it) }
            }
            .background(pal.card.copy(alpha = 0.9f), shape).border(1.dp, pal.line, shape)
            .semantics { contentDescription = PanoramaOneX.SPOKEN }
            .clickable(role = Role.Button) { PanoramaOneX.press(context) },
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        BasicText(
            PanoramaOneX.LABEL, maxLines = 1, softWrap = false,
            style = TextStyle(color = pal.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
        )
    }
}
// end T500
