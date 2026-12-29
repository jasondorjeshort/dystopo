---
date: 2026-12-24
status: open
area: android / MapLibre Native rendering
---

# MapLibre at times stops drawing at launch with its last tiles answered and undrawn

## Question

Some cold starts never came to rest: the map kept a partial picture, and what waits for the first whole picture (the fetches behind
the view, T368) waited with it, until the camera moved. What ends the drawing, and does a newer MapLibre fix it?

## What was tried

MapLibre Native Android 11.13.5, OpenGL, `SurfaceView`, on the emulator (Android 15, 4 GB, x86_64), a map of Rainier at z14 with a source set.

- The view tour's cold start, v0.1.60 and T602's builds in turn, each on a fresh boot; the state of the map (`GET /health` `map`) saved after 45 s.
- Ten force-stopped and restarted launches of v0.1.60 in one boot, the state read without `/health`, whose reader asks for the missing frame.
- Reading MapLibre's source at the tag `android-v11.13.5`, and its change log and issues up to 13.8.1.

## Result

**How often.** In the tours v0.1.60 hung in 1 of 6 first starts after an install, T602's builds in 3 of 8 (1 of 4 and 2 of 4). In the ten
restarts it hung in 0; those were whole within 3 to 5 s, while the last tiles of the hung ones came after about 11 s. So it
belongs to slow first starts, is not new, and these counts do not tell the builds apart.

**Not seen again** (2026-12-25, T602's last build). Twenty first starts of it and twenty of v0.1.60, each with its line cache cleared and the phone's file cache dropped: none hung; nor did
six tours, three of each. The PC was less busy than before (about 20 % of its CPU used against 24 to 30 % in the tours that hung), which may be why. So
no hung start has yet shown whether the guard below mends one.

**What it looks like.** Three hung starts were recorded (one of v0.1.60). In each the last tile was answered (200) between 0.2 and 1.3 s after the last
frame; none was pending; the last frame was a partial one; no frame followed for 37 s or more. No style load and no elevation refresh of ours
came after the first style. Reading `/health` then asked for one frame, the camera moved on to the next view, and the drawing went on; whether that one frame alone would
have made the picture whole was not measured.

**What reading rules out** (file names of MapLibre's repository). Every tile that is laid out asks for a frame:
`GeometryTile::onLayout` and `RasterDEMTile::onParsed` call `onTileChanged`, then `RenderOrchestrator::onTileChanged`, `onInvalidate` over the
map thread's mailbox, `Map::Impl::onUpdate`, `AndroidRendererFrontend::update`, its `AsyncTask`, and `requestRender` on the GL thread. Along that way:

- The GL thread (`MapLibreGLSurfaceView.guardedRun`) clears `requestRender` under its lock before it draws, so a request made during a frame gives another.
- `RunLoop::Impl::wake` joins wakes with a flag that both callbacks clear before they work off the queues, so a wake between is not lost.
- `AsyncTask` could lose a send made by a second thread between `queued = true` and `removeRunnable`; the only sender here is the map thread itself.
- `Mailbox::push` schedules whenever the queue was empty, and `receive` again when it was not.
- An icon the style lacks is answered in the next frame only (`ImageManager::notifyIfMissingImageAdded`), but `Map::Impl::onStyleImageMissing` asks for that frame.

So the reason is not known. Not looked at: the file source and the HTTP client between the answer and the tile, and the worker threads' scheduler.

**Newer releases.** A search of the change log from 12.0.0 to 13.8.1 (repaint, idle, race, blank, stuck and the like) finds no such fix. The nearest: 13.8.0 and later redraw an idle map after a source or a tile option changes, and a
`TextureView` whose window comes back. Six searches of the issues found none that describes it, and the titles of the later commits to `run_loop.cpp`, `mailbox.cpp` and `map_impl.cpp` name none.

**The guard** (T602, `RepaintWatch.kt`): a map with a partial picture, nothing pending and no frame for 2 s asks for one by itself, then after 4, 8, 16 and 32 s, at
most five in a row; a tile that came or a camera move starts the count again. `GET /health` `map.repaintKicksOwn` counts them: a rising figure in the field is this finding.

**The guard does not mend every such view.** Once, in airplane mode, a view stayed partial for all of the 135 s it was watched, though the app asked for
five frames of its own. The network had been cut just before the camera moved to that view (z11 beside the Rainier map, nothing browsed kept, no area). No elevation fetch
was in flight, ten had landed, and none waited to be started; the app asks for a frame only with no tile pending at its server, so none was. Which tiles MapLibre
still missed is not known: the request log and the tiles' answers were not saved. Three more offline views (one of them this view with an area under it) were whole within 3 to 4 s.
What waited on that view, an elevation refresh for a tile that had landed, no longer does (`BehindHold.View.refreshDue`: 3 s with nothing coming, 20 s at most).

**One proven way to such a picture, mended** (T586, 2026-12-29). A tile that the app's server did not answer within 10 s timed out in MapLibre's client, and MapLibre does not ask
again for it while it stays in view: the picture stays partial with nothing pending, and no frame makes it whole. The app now waits 120 s (`MapHttp.kt`). The three hung starts above
had every tile answered, so they are not explained by it; whether the offline view was such a one cannot be told any more. See `2026-12-29-no-tile-was-answered-for-11-s-after-a-cold-start-offline.md`.

**Seen beside it, and left.** Tiles that landed for one view and were not yet drawn when the camera moved on are drawn once the next view is whole. They join that view's
own refresh where it fetches elevation behind itself; where it does not, its elevation and contours are made once more with nothing changed, as in v0.1.60.
Leaving that out means comparing every drawn tile's copy before a refresh and remembering the tiles out of view, at the risk of one left undrawn.

## Next

- The next time: the request log, each tile's last answer, the server's open requests and the phone's log, saved before anything asks for a frame.
- First starts on a busier PC: how many hang, and whether the guard's one frame makes the picture whole.
- If it matters more: MapLibre's own log of tile operations (`onTileAction`) in a hung start says whether the last tiles were laid out (`EndParse`) before the last frame or never told.
