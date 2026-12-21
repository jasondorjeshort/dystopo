# Wave 59: two routing fixes from the owner's v0.1.57 report, the panning crash, Panorama names at the edge, the sweep's time limits, and water in the sky views (planned 2026-12-18 and 2026-12-19; launched 2026-12-19)

The owner, 2026-12-14: "earmark these fixes - even if they don't work out perfectly - for the next wave"; the
weights' Plan "Yes, as planned". The owner, 2026-12-18: add the sweep timing task (the queued "After T486", time
half); GPU mode ruled out ("Right, lets rule it out": T486 measured the emulator's growth in every GPU mode);
record-based or both, "We could have a critic pick for us; otherwise I don't care": the critic picked record-based
only (T528). The Panorama camera's next pass waits for the owner's phone session at a public summit on v0.1.58
(ADR 0083: pass 2 waits for that figure).

**Order:** lane A (routing, in series): T524, T525, T526; the bugfixes do not wait on the setting's screens (B5).
Lane B: T527 (the crash, added 2026-12-19), then T528, then T529 (Panorama names at the edge, added 2026-12-19). Two Gradle/emulator lanes. After T525 merges: a chore rebuilds the live server's shipped graphs (A2).
**Files in series:** `RoutingGraphBuilder.kt`, `GraphTiles.kt` (`GraphTileFile.VERSION`), `PackDerived.kt` (T524,
then T525); `Router.kt` (T525, then T526); `RouteCommand.kt`, `devtool-commands.md`, `docs/SERVER.md` (T524,
T525, T526); `tools/android-ui.py` (T525 the `route-avoided` step in place, T526 an end block); T528 touches no
routing file. T402's parked branch also edits `sweep.ps1` (G1).
**Formats (ADR 0033):** `GraphTileFile.VERSION` 6 to 7 (T524) and 7 to 8 (T525): phones rebuild their area graphs.
T526 adds one synced settings key.
**Release:** the crash fix ships with the wave, not its own release (the owner, 2026-12-19: "With the wave").
**Reviews:** two critic passes (Fable), kept outside the tree; the bracketed ids (A1, B3, D1, E1...) are their findings.
**Allowance:** the 7-day meter at 12% at planning; six tasks; T524 1.5, T525 1.2, T526 0.8, T528 1.0, T527 1.6, T529 0.3, critic 0.5 (+0.2 for T527's and T529's pass), rebuild chore 0.2, closing sweep 2, release
0.5: about 9.8 points, under the 7-day hold.
**Water** (added 2026-12-19 by the owner through D60: "I had meant for this one task to be square-pegged into the current
wave, which is actually 59"; then "yes, launch the water proposal and send D59 the task(s)"; idea
`2026-12-02-water-in-the-horizon-and-panorama.md`, its Plan; critic-reviewed with wave 60, round 3, the R3-n brackets):
T544 (the proposal, no Gradle) is run from the D60 session in the second checkout: its proposal, critic and ADR text land
on `main` from there. Then a third series, never a third Gradle lane on this PC: T545 after T529 merges (`PanoramaScene.kt`)
and T544's ADR; T546; T548 after T526 merges (the settings files); T547. Land cover rides behind a debug switch only; roads
stay in Later. Water at a height (frames aloft) waits for wave 60's T532/T533.
**Files in series (water):** `PanoramaScene.kt` (T529, then T545); the settings files, `tools/android-ui.py`,
`tools/a11y-baseline.json` (T526, then T548, end blocks); `HorizonRoutes.kt` (T546's end block).
**Allowance (water):** + T544 0.4 with its critic, T545 1.0, T546 1.2 (single verifier +0.2), T548 0.8, T547 0.6: about
4.2, wave 59 about 14; the meter read 14% of the week at the add.
**T550** (added 2026-12-19 by the owner: "We can add it to this wave"): the PC's load measured, a launch gate in place of
the fixed lane count; Opus, beside the lanes, its `check` started only when its own gate says `launch`; + 1.0, wave 59
about 15; the meter read 16% of the week at the add.

**At the close** (2026-12-21): the 7-day meter read 32% against 12% at planning, 20 points read against about 16 figured (15 tasks with T551 and T552, the closing sweep, its counted rerun and the release), inside five points, so the figures of the `wave` skill's step 4 stand; the wave's agents took 8.19M fresh tokens over 16 tasks (T553 stopped before a commit), 0.51M a task, an undercount: T525's and T529's implementers read 0 (their transcripts not found). The meter was shared with D60's wave 60 planning and the owner's other sessions.

**Cost per task** (`python -I tools/agent-cost.py <Tnn>`, 2026-12-21; the lines as the tool prints them):

- T524: 7 agents, 795.2k fresh tokens (input, cache write, output), 55.8M cache read, 752.8k in final contexts; 7-day meter 12 to 14 (shared with other work)
- T525: 6 agents, 293.9k fresh tokens (input, cache write, output), 59.5M cache read, 689.1k in final contexts; 7-day meter 14 to 18 (shared with other work)
- T526: 4 agents, 762.9k fresh tokens (input, cache write, output), 44.6M cache read, 335.7k in final contexts; 7-day meter 18 to 19 (shared with other work)
- T527: 5 agents, 945.5k fresh tokens (input, cache write, output), 78.8M cache read, 460.7k in final contexts; 7-day meter 12 to 15 (shared with other work)
- T528: 5 agents, 217.9k fresh tokens (input, cache write, output), 35.1M cache read, 445.6k in final contexts; 7-day meter 15 to 17 (shared with other work)
- T529: 5 agents, 172.1k fresh tokens (input, cache write, output), 4.8M cache read, 391.2k in final contexts; 7-day meter 17 to 17 (shared with other work)
- T544: 3 agents, 591.6k fresh tokens (input, cache write, output), 7.1M cache read, 403.0k in final contexts; 7-day meter 15 to 16 (shared with other work)
- T545: 3 agents, 732.8k fresh tokens (input, cache write, output), 26.1M cache read, 223.5k in final contexts; 7-day meter 17 to 18 (shared with other work)
- T546: 3 agents, 792.0k fresh tokens (input, cache write, output), 36.3M cache read, 318.9k in final contexts; 7-day meter 18 to 19 (shared with other work)
- T547: 3 agents, 783.8k fresh tokens (input, cache write, output), 40.8M cache read, 431.3k in final contexts; 7-day meter 19 to 20 (shared with other work)
- T548: 4 agents, 731.1k fresh tokens (input, cache write, output), 37.4M cache read, 291.4k in final contexts; 7-day meter 19 to 20 (shared with other work)
- T549: 3 agents, 255.3k fresh tokens (input, cache write, output), 12.6M cache read, 255.2k in final contexts; 7-day meter 16 to 16 (shared with other work)
- T550: 3 agents, 387.8k fresh tokens (input, cache write, output), 22.0M cache read, 312.8k in final contexts; 7-day meter 17 to 18 (shared with other work)
- T551: 3 agents, 437.3k fresh tokens (input, cache write, output), 20.7M cache read, 360.5k in final contexts; 7-day meter 20 to 20 (shared with other work)
- T552: 3 agents, 241.1k fresh tokens (input, cache write, output), 10.7M cache read, 219.4k in final contexts; 7-day meter 25 to 25 (shared with other work)
- T553: 2 agents, 45.5k fresh tokens (input, cache write, output), 162.8k cache read, 44.2k in final contexts; 7-day meter 28 to 29 (shared with other work)

### T524. Roads cut at a tile border join (finding 2026-12-14; the owner's report on v0.1.57-alpha)
**Goal:** `docs/findings/2026-12-14-roads-cut-at-a-tile-border-stay-apart.md`, its Next. Where a road runs almost
along a z14 tile border, each tile simplifies it differently and the two cut ends land just over a metre apart
(1.02 m and about 1.2 m in the owner's case); `RoutingGraphBuilder.SNAP_M` (`:907`) is 1.0 m, so they never join; a
drive detoured 22.4 km / 2,165 s where the joined road is about 16.9 km / 870 s. Build a **border join pass** (A3):
keep the clip flag for every line (today `acc.clips`, `:296-305`, `addClipped` `:316`, only for bridges and tunnels);
after the 1.0 m snap (`:391-409`) and before the crossings, take cut vertices that are still a line's end used once;
pair each with the nearest such vertex on the same border line (the same x or y multiple of 4096 in the frame) from
the tile on the other side, same level, `mayJoin` class (`:819`) and name, mutual nearest, within W. "Still
unjoined" protects a divided road's two carriageways. W is chosen from a measurement (A5): for the border dead ends
on `rainier-park` and `mont-blanc`, the distance to the nearest opposite unjoined end in bands (1, 2, 5, 10, 25 m);
the draft's guess is 3 to 5 m. **The phone's second border** (A1): the phone builds through
`PartitionedGraphBuild.build` (`AreaRouting.kt:321-326`); at a z11 partition edge lines join by the seeded band
(`band = 2 * tol` `:186`, `reach = 3 * tol` `:154`), whose `Seed` and `StagedPart` carry no cut flag or class: carry
them, widen the band to W, bump the staging key `DYSP1` (`:330`) so a half-staged build of the old shape is cleared;
the partitioned file stays byte for byte the one pass's. **The version** (A2): `GraphTileFile.VERSION` 6 to 7 (area
graphs rebuild only on a fingerprint change, `AreaRouting.kt:196`; `RoutingGraph.VERSION` is the body format and
rebuilds nothing), with its reach. The coarse path (`COARSE_SNAP_UNITS` `:855`, already 2 units at z7) is unchanged
(A7). Between graph files the join is `GraphPieces.JOIN_M` 2.0 m (`TiledGraph.kt:167`): out of scope; quote
`twinStats`' none-within count on a public pair, and a follow-up if not zero (A4).
**Owns:** `shared/.../routing/RoutingGraphBuilder.kt`; `PartitionedGraphBuild.kt` and `PartitionedGraphBuildTest.kt`;
`GraphTiles.kt` (the version and its message branch `:283-288`); `PackDerived.kt` (`:96`, `:109`); serverlib
`PackCatalog.kt`, `BuildRoutes.kt` (`:510`) and `ShippedGraphCatalogTest`; `docs/SERVER.md`; a new test in
`shared/src/commonTest/.../routing/`; the finding (resolved, Result with the figures); `devtool-commands.md` only if
`route area`'s output gains a field.
**Interacts with:** T525 (the next version bump, the same builder file); the rebuild chore after T525.
**Done when:** synthetic tests: one road clipped into two tiles with cut points 1.5 m apart along a shallow-angle
border routes through; the same across a z11 partition edge through `PartitionedGraphBuild`; two roads 4 m apart
across a border that differ in class or name, or are each already joined to their own twin, stay apart (A6); a
bridge cut at a border keeps its level. The band measurement above quoted, W stated, ends with no partner counted
and listed (A5); `borderJoins` dead ends before and after on `rainier-park` and `mont-blanc`; `route area`'s
one-pass comparison still equal on `rainier-park`; `route --tour` (`devtool-commands.md:246-250`, five drives)
unchanged or each change explained (A7); the owner's case replayed from the brief's private ends (never committed):
drive, walk and bike, distance and time before and after; `check` green. Size 1.5, Opus, lane A first.
**Checks:** `{"checks":[]}` (all in Done when; the verifier is runner and judge).
**Brief only (private):** the coordinator's private case and files, in the brief.
**Status:** merged 2026-12-19 (a096de98); a runner and a judge, FIX on a `routes` red not reproduced in four solo runs (two on main, two on the branch), then MERGE WITH NOTES. Follow-ups: the `routes` part records which graph each route used (pack, shipped or built, area or disc) and a red `routes` keeps `routes.json`, `ui/routes` and logcat (the one-off's graph source is unknown); a vertex near a partition corner seen by three partitions may join differently from the one pass (theoretical, KDoc notes it); the live server's shipped graphs rebuild after T525 (chore).

### T525. Bike and foot weights: the fix (idea 2026-12-10, its Plan items 1, 2, 4, 5; after T524)
**Goal:** `docs/ideas/2026-12-10-bike-routes-shut-out-of-trunk-roads.md`, its Plan, the weights only (the setting is
T526). Bike in `CostModel.classWeight` (`Router.kt:112`, BIKE `:125`): trunk 1.15, open by default and closed in
the countries whose OSM default is no (FR, AT, BE, HR, DK, HU), motorway closed, primary 1.3, secondary 1.15,
tertiary 1.05, minor 1.0, cycleway 0.9; foot (`TravelMode.HIKE`, and CROW as today, `:114`): trunk 1.8 (same table),
primary 1.6, secondary 1.45, tertiary 1.3, minor 1.2, service 1.3, track 1.1, path 1.0, motorway closed; classes the
Plan does not name keep today's values; climb terms kept (`slopePenalty` `:361-368`); `minWeight` (`:358`) follows
(B6). **The country table** (B7): `classWeight(c)` takes a class only (`:179`); resolve the country per edge from its
node or per graph piece, never once per route; band accuracy in the KDoc, public test points as `DrivingSideTest`
has; no registry entry, for the reason `DrivingSide.kt` gives. **The component labels** (B1, blocking): the builder
labels the foot network with `CostModel(TravelMode.HIKE).usable` (`RoutingGraphBuilder.kt:581-598`) and
`TileRouter.separate` (`Router.kt:1054-1077`) fails a hike or bike route before any search when the ends' labels
differ; the labels follow the new rules (bike and foot close exactly the same edges, both read the foot labels,
`RoutingGraph.kt:139`), and `GraphTileFile.VERSION` 7 to 8 so stored graphs rebuild. **T480's avoided** (B2): its
`route-avoided` step (`tools/android-ui.py:11049-11073`, "Avoids US 12 (closed to bikes here)", a US trunk) and
`AvoidedTest.kt:37-39` assert the closure removed here: move both to a motorway or to a trunk inside a closed box
(the French side of `mont-blanc`), or retire the step to the unit test; the `route.avoided` help re-read. No tile
format change (per-road `bicycle`/`foot` access is a later data pass).
**Owns:** `Router.kt` (`CostModel`, the KDoc `:60-65`), a new country table file beside `DrivingSide.kt` and its
test, `RoutingGraphBuilder.kt` (the labels only), `GraphTiles.kt` (the version), `PackDerived.kt` and serverlib's
catalog if the bump reaches them, `Avoided.kt`, `AvoidedTest.kt`, `BikeValleyRoadTest.kt` (T484's two `@Ignore`
cases on) and a foot test, `tools/android-ui.py` (`route-avoided` in place), the `route.avoided` help,
`docs/PLANNING.md`'s routing weights section, the idea file (the Plan reduced to item 3, T526's).
**Interacts with:** T524 (merged first; its version 7); T526 (the setting reads these weights); the rebuild chore.
**Done when:** T484's two cases pass; the foot case (a valley highway against a route five times its length with
about 2,500 m more climb: the highway wins; a side road of similar length still beats the highway); a test with two
networks joined only by a trunk that routes on foot and by bike, and stays apart inside a closed-country box (B1);
the owner's two cases replayed from the brief (bike and hike, distance and climb against the reference router's
figures in the idea); `route --tour` unchanged (drive weights untouched); bike and hike routes on `rainier-park` and
`mont-blanc` before and after; `route-avoided` green on its new case; `check` green. Size 1.2, Opus, lane A after T524.
**Checks:** `{"checks":[]}` (all in Done when).
**Brief only (private):** the coordinator's private case and files, in the brief.
**Status:** merged 2026-12-20 at 087db3b5 (Haiku runner and Sonnet judge, MERGE WITH NOTES: startup not judged, PC busy; sky-agree the known case). Follow-ups: Switzerland (the owner's call); the walk's climb (T526 or a lower foot trunk weight); ends snapping onto an isolated footway; no live Avoids frame.

### T526. A Busy roads setting for bike and foot (the idea's Plan item 3; after T525)
**Goal:** "Busy roads": Avoid, Balanced, Prefer, default Balanced (T525's weights); Avoid doubles each class's
excess over 1.0 and closes nothing, Prefer halves it; a weight under 1.0 (cycleway 0.9) stays as it is; the
heuristic stays admissible under Prefer (a test on `minWeight`) (B6). **Where it enters** (B3): a `CostModel` field
passed by `TileRouter` as `metric` is (`:946`, `:1602`); the callers that carry it are named in the report (the
planner, reroutes, `LoopPlanner`, best start) and those that need not (time-only uses); server-planned routes carry
it: `RemoteRouter.kt:50-51` sends it, serverlib `RouteRoutes.kt` takes `busy=` (KDoc). A synced key, a Settings row
with help beside its control and T503's keywords, a debug route field; `route --busy` in the devtool.
**Owns (B4, T515's list):** `app/AppSettings.kt`, `app/sync/SettingsSync.kt`, `app/settings/SettingsLayout.kt`,
`SettingsPages.kt`, `app/SettingsRoutes.kt`, `shared/.../controls/AndroidControls.kt` (`ROWS`),
`tools/demo/controls.json`, `SettingsRegistryTest`, `HelpRegistryTest`, `SettingsRoutesTest`, `Router.kt` (the
field), `RemoteRouter.kt`, serverlib `RouteRoutes.kt`, `docs/SERVER.md`, `RouteCommand.kt`, `devtool-commands.md`,
`tools/android-ui.py` (`settings-mirrors`, an end block), `tools/android-a11y.py` and `tools/a11y-baseline.json`,
`docs/reference/android-app.md`, the idea file (deleted).
**Interacts with:** T525 (merged first).
**Done when:** the three registry tests green with the key; `settings-mirrors` with it; `POST /settings` then the
route debug field shows the value and a changed plan on a public case; T503's search finds the row; a11y at 1.0 and
2.0; the row's screenshot and its strings in the report; `route --busy avoid|prefer` on `rainier-park` quoted;
`check` green, steps run with `--check-first`. Size 0.8, Opus, lane A after T525.
**Status:** merged 2026-12-20 at b2d1ceee (Haiku runner, two runs, and Sonnet judge, MERGE WITH NOTES: tour not judged, PC busy). Follow-ups: the row beside Plan drives for; `POST /route/edit` plans Balanced; stale names of the deleted idea file; a stricter load gate for timed steps.

### T527. Hotfix: panning with no pack under the view starts hundreds of threads (issues #36, #37, #38; the owner's crash on v0.1.57-alpha)
Critic review-2 folded (D1-D12, X3).
**Goal:** the owner's phone (512 MB heap) froze 5.3 s and crashed with `OutOfMemoryError` while panning thousands of
miles from any pack: in the fatal minute threads went 120 to 372, heap 35 to 524 MB, `contourServed` 13 to 67, trims
1 to 5 (the diagnostics file stays private). The crash sites (`ReadoutSettings.key` on
`dystopo-readout`; Compose text layout on main; `DecorView.toString` under `mapView.onResume`) are victims. Not a
v0.1.57 regression (T85/T404, since v0.1.47-48).
**Root cause, the thread half (proven):** in `androidApp/.../app/online/DirectSources.kt` (`DS`) both `requestPool`
(`:214`, T88) and `contourRenderPool` (`:836`) are `newCachedThreadPool`s and `inFlight` is a map of `Lazy` (`:417`),
so every waiter is a thread: `contourWindow` (`:854`) spends a pool thread per in-flight DEM tile on `job.value`
(`:870`) and per window tile runs `viewTile` (`:872`), which above `viewFirstZoom` goes to `synthesize` (`:759`), which
submits one task per source to the same pool and blocks in `j.get()` (`:769-770`); those block in `rendered()`
(`:623`, `job.value` `:633`) behind renders holding one of `MAX_TILES_IN_FLIGHT` (10, `:1338`). A further parking path
(D4): the pyramid's fetch calls `rendered()` synchronously (`:746`) inside `DemPyramid.window` under `Load`'s monitor,
and where the top tile has NaN cells `fillFromAncestor` (`DemPyramid.kt:312-316`) renders ancestors nobody made. On
`CONTOUR_WAIT_MS` (7 s, `:1409`) nothing is cancelled and the next ask adds another set. Reproduced on an emulator with
no packs, direct sources: threads 107 to 623 at Mont Blanc z12, 413 to 888 in cold pans at heap limits 96-256 MB,
up to 877 at Rainier, Glacier and Bonneville (z12); `direct-contour-dem` the largest share.
**The heap half (open):** no emulator run ran out of memory (heap peak 187-339 MB in the owner's pattern at Bonneville,
512 MB heap; 391 to 1498 blocking-GC waits per cold pan at low heap). Threads parked in `synthesize` wait at `:770`,
before `p.window` (`:775`), so they hold no window array. Candidate holders: the synthesis pyramid's 32 decoded tiles
(8 MB, `:744`), replaced on every failure and trim (`:778`, `trimMemory` `:1127`) while running windows keep the old;
`contourPyramid`'s `DemPyramid` per contour tile (`:1562`) and its PNG map; `HeapGuard`'s 32 MB per render
(`HeapGuard.kt:55`) for ten slots. `HeapGuard` and `RenderSlots` claim to bound render memory and the phone still ran
out, so the question is what the guard does not count. Most likely trigger: the owner's pattern on a slower device.
**The fix:**
1. **No thread waits on a task.** A render (`renderAndRecord`) is a leaf task that waits on no task; `synthesize`,
   `viewTile` and `contourWindow` never run on the render pool; `inFlight` holds `CompletableFuture`s and waiters
   compose (`allOf` + `get(timeout)`) instead of spending a thread; the pyramid's fetch (`:746`) is covered by the same
   invariant. Failure (D9): today `lazy` re-runs for each waiter after a throw, and a map request that joined a
   contour render given up as stale renders the tile itself (`:634-636`); a future caches the failure, so a failed or
   stale key gets a new future on the next ask, tested.
2. **Bounded, and a tile the view wants is queued, never refused** (D1). MapLibre does not ask for a 503 again by
   itself (`OnlineService.kt:338-341`, `DS:1400-1408`; the comment at `TileService.kt:957` is stale and is fixed); the
   only retry is `refreshWhenRendered`'s style reload (`OnlineService.kt:343-359`, `readyForRefresh` `DS:224-239`),
   which blanks the map 2 to 5 s. So: bounded workers, a queue whose entries re-check `wanted()` when taken (as
   `renderAndRecord` does at its permit, `:707`), stale ones dropped; `request()` never throws (D2). If any refusal
   remains, its key stays `awaited` until the pool has room and it is counted, so the reload runs once, not in a loop.
   The bound comes from a count (D6): a new counter of peak concurrent `request()` calls and contour windows on a cold
   `rainier-park` z12 view, read against T88's reason for the pool (six waiting requests starved a view, `:210-214`;
   `FETCHER_IN_FLIGHT` 48, `:1340-1345`).
3. **On a `contourWindow` timeout** queued tasks whose `wanted()` is now false are dropped; a render that started, or
   that the view still wants, goes on (D5: renders are shared by key with the map's DEM requests and the sharpen pass).
4. **Downloads are never refused** (D3): `AreaDownload.kt:1816`, `LocalPackBuild.kt:197`, `AheadPrefetch.kt:205` and
   `OnlinePeaks.kt:278` render through `DirectSources.download`; their renders run on the caller's thread or block. The
   per-thread state travels with any render moved to another thread: `downloading` (`:1378`), the pyramid's `failure`
   (`:734`, `:740-753`), `windowIncomplete`, `skippedHalo`, `SourceIo.withPriority`.
5. **High-water figures** (D8) in `GET /online` and, where it has a place, the diagnostics export: threads, each pool's
   size and queue length, dropped, heap peak, so the owner's phone on the next release answers what the emulator cannot.
6. **The heap dump.** Before the fix, an `am dumpheap` at the Bonneville zoom-in peak; its top retained classes compared
   with the guard's ledger (`GET /online` `memory`: `committedBytes`, `heapWaits`, `memoryTrims`, the last trim's live
   bytes). What it names in this path is bounded in this task; anything else stays open in the finding.
While there: `DemPyramid.window` allocates `values` after `covers()` (harmless, not the heap cause);
`PeerFiles.kt:51` is held to `AHEAD` = 4 a stream (`:132-134`), one line in the report.
**Owns:** `DirectSources.kt`; a new plain class beside `RenderSlots.kt` for the pool and in-flight logic, tested in
`androidApp/src/test/.../app/online/` (beside `DirectSharpenTest`, `HeapGuardTest`); `OnlineTiles.kt` (`:283`, `:552`)
and `OnlineService.kt` (`:520`, the refresh) for the call sites; `TileService.kt` (the comment at `:957`);
`shared/.../tiles/DemPyramid.kt` (no `java.*`) and its test; the diagnostics export for the high-water line;
`docs/reference/android-online.md`, `docs/reference/android-debug-routes.md` (the counters), the class KDoc (`DS:56`,
"Costs are capped"); a finding: the thread burst resolved with the figures, the heap half `open` unless the dump
closes it (issues #36 to #38 closed only as far as that).
**Interacts with:** none of lane A's files; T528's sweep (rebase only). Its emulator is its own AVD by serial (heap
limit changes restart it; `pm clear` before every run), never one a sweep or lane A uses (X3).
**Done when:**
- A unit test: many concurrent contour requests over a cold synthetic source, a pool of two, a source with NaN in its
  top tile (the ancestor walk): all finish, none hang, workers never past the bound; the failure and stale cases (D9).
- The emulator repro from `pm clear` each run, the brief's scripts copied into the implementer's own `out/` with
  serial, port and token as parameters (D10), public places only: Mont Blanc z12 pan 0.05 deg every 0.5 s x 20;
  Glacier z13 with Map/Panorama switches; the owner's pattern at Bonneville (z10.5 to z14 in 0.5 steps, pan at z14,
  Panorama once and back) three times. Before and after (D7): process threads at most the still-camera baseline + 100 on
  every run (before: 413 to 888); each `direct-*` thread name at most its pool's size (`/proc` comm); blocking-GC waits
  per cold pan at least halved; the Bonneville heap peak over three runs not above before's (187-339 MB); a
  `debuggerd -j` dump with no pool thread parked on a task.
- No reload loop and no holes (D1): `renderRefreshes` and the `d503`/`c503` counts per cold pan before and after (no
  more reloads than before); at rest every contour tile of the view present (a screenshot against a warm-cache one).
- T88's figures (D6): cold-view time to idle and time to first contours at `rainier-park` z12 before and after, within
  run-to-run spread or better.
- A small area download on direct sources at `rainier-park` finishes with the same tile count as before; a
  `LocalPackBuild` run (D3).
- The dump's top retained classes quoted against the ledger (fix 6).
- The sweep's online parts by name (`sweep.ps1 -ListParts`, then `-Only` them) green; `check` green. Size 1.6, Opus,
  lane B first.
**Checks:** `{"checks":[]}` (all in Done when).
**Brief only (private):** the coordinator's private case and files, in the brief.
**Status:** merged 2026-12-19 (9f270a3f); a runner and a judge, MERGE WITH NOTES. Follow-ups: read the diagnostics' `direct` section from the owner's phone after the release (a phone heap dump if it still runs out of memory); the heap half of the finding stays open; `PeerFiles.kt:51` grows with concurrent peer fetches (left); the emulator's host process grew about 0.3 GB a minute during the runs (the guard stopped it once at 22 GB).

### T528. The sweep's time limits follow the record (the queued "After T486", time half; record-based only)
**Goal:** part ceilings are hand-set (`tools/sweep.ps1:374-453`: `$ceilings` `:386`, a11y per machine `:397-409`,
features per machine `:433-434`, overrides `:447-451`, `Part-Ceiling` `:453`) and raised by hand when a part grows
(wave 58: T497's and T515's features-sky, T507's features-routes); the ceiling chore wave 58 planned never ran.
**The rule** (the critic's decision; no stall stop, no `stall` code): ceiling = min(2 x table, max(table, 1.5 x R)),
R the largest counted time of the part's last three eligible runs on this machine label. The floor is the table
(per-machine tables included, `-PartTimeout` for a part with none), so an empty record behaves as today and the
two-humped parts (`check` in a fresh worktree, `update`, booting parts) are safe (C3); the cap keeps every hang
bounded. **Counted seconds** (C1): elapsed less the time the deadline was moved (in-part reboots, the waits at
`:1038` and `:1412-1415`, `:431`), not `steps.tsv`'s wall time. **The record** (C2): `sweep.ps1` writes it at each
part's end (T486's `durations` exist only under `--prev`, which `verify-task.ps1` never passes); an untracked,
append-only JSON-lines `sweep-times.local.json` at the main checkout's root, found through the git common dir as
`machine.local.json` is (`:399-407`), `DYSTOPO_SWEEP_TIMES` overriding (the second checkout shares one through it);
one line per part run: part, machine, counted seconds, commit, date. Eligible: exit 0, first attempt, not retried,
no `-InjectHang`/`-InjectSlow`, same machine label, closing and verification sweeps alike. The window slides, never
under the floor. **Not record-based:** `device-boot`, `bothunits`, `matrix`, and `device-tour` (products of runs or
devices, C7); `-PartTimeouts` wins over all. **Stays fixed:** `-TimeoutS`, `$outsideTimeoutS`, `$releaseBuildS`,
the reboot's 1500 s, adb's 60 s, `verify-task.ps1`'s own step limits (T520's 4200 s) and `-SweepCeilingMinutes` as
the outer backstop (C4). `-TimesFile <path>` and `-NoRecord` so tests pin `ceilingS` with a fixture (C5). **Also (D58, at wave 58's close):**
the `sky-agree` entry in `tools/sweep-known.json` ran `until: 58` (3.1 m against 3 m, finding
`docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`); the next closing sweep reads it red:
extend it to `until: 61` with the finding named, the coordinator's ruling (a tolerance case, not a product defect). The
board's Later lines this task answers (T505's, T507's and T515's ceiling halves) are struck at the paste.
**Owns:** `tools/sweep.ps1` (the ceilings block, the record's write, the two parameters), `tools/test_sweep_parts.py`,
`tools/test_verify_task.py` (`:279-297`), `tools/test_two_maps.py` (its `Part` text-order assertion), a fixture
file, `tools/sweep-known.json` (the `sky-agree` entry only), `.claude/skills/sweep/SKILL.md` (ceilings), `docs/reference/verifying-a-task.md`, `.gitignore` (the record),
`tools/sweep.sh` if it passes ceilings; the queued entry (removed at the paste).
**Interacts with:** T402's parked branch (`sweep.ps1`); every verification reads the ceilings (rebase only).
**Done when:** `-ListParts` shows each part's `ceilingS` and `source` (record, table, cap, override); with a fixture
record under the table the table shows, over the cap the cap shows; a part run past its table value but inside its
record finishes ok (an `-InjectSlow` child printing a line every N s; its `steps.tsv` line quoted); an injected
slow run is not recorded; `-Only server -InjectHang server` still ends at its ceiling; the ceilings on this PC
listed per part before and after one real sweep writes the record; `check` green. Size 1.0, Opus, lane B.
**Checks:** `{"checks":[{"name":"sweep-parts","run":["python","-I","tools/test_sweep_parts.py"],"exit":0},{"name":"verify-task","run":["python","-I","tools/test_verify_task.py"],"exit":0},{"name":"two-maps","run":["python","-I","tools/test_two_maps.py"],"exit":0},{"name":"hang","run":["powershell","-ExecutionPolicy","Bypass","-File","tools/sweep.ps1","-Only","server","-InjectHang","server","-PartTimeouts","server=30"],"exit":3}]}`
**Status:** merged 2026-12-19 (e952a78a); a runner and a judge, MERGE WITH NOTES. Follow-ups: `check`'s 2400 s table is too short in a fresh worktree under a second lane's load and a timeout is never recorded (raise the table or exempt `check`); two verifications at once need distinct `-SweepArgs "-BasePort ..."` (the default 8980 clashed); the `sweep.ps1` header's T191 paragraph quotes old table numbers; the main record is empty until a closing sweep writes it (this run's copy kept outside the tree, not seeded); `features`, `features-sky` and `features-routes` get their first record lines at the closing sweep.

### T529. Panorama: a peak's name slides off the edge instead of vanishing (the owner on v0.1.58-alpha, 2026-12-19)
Critic review-2 folded (E1-E6).
**Goal:** the owner, with two screenshots (a public range; names never committed): "When we scroll the marker for the
peak off the screen the tag disappears. The scrolling the other way is very smooth ... on this side we can do a tiny
scroll and get a big change with the full tag jumping on and off. Yeah I think we should change this in 59, unless the
cost (phone resources) is too high." Sliding is the owner's choice (2026-12-19: "We definitely want them to slide.");
no pin-to-edge design. **Cause** (E1): since T514 the Panorama's peak names are the place's layout filtered per frame:
`PanoramaPlot.kt:191` passes `layout`, `PanoramaScene.kt:158` takes `layout.onLens(lens)`, and `SkyNames.kt:204-207`
drops a name when `lens.mark(...)` is null (`LensView.kt:169`), so a name right of its mark vanishes whole the frame
its triangle crosses the left edge. `HorizonLabels.place` serves only towns, flights and the devtool's no-layout path.
**The fix:** `onLens` projects with `lens.project` (`LensView.kt:127`, on the view or past its edge) and keeps a name
whose box at that mark (`Name.at(m, dp).box`, and its leader) still meets the view; the picked name's branch
(`PanoramaScene.kt:164`) the same. Each name's offset is fixed in the layout, so no collision changes and no placement
work is added; `HorizonLabels.kt` is untouched, so the round plot is unchanged by construction. Drawn and reported
(E3): the triangle and leader slide out clipped like the name (the plot's canvas clips, checked); `GET /panorama`
`names.shown` may list a mark outside the plot and such a name is not in `leftOut` as off the view
(`PanoramaScene.kt:185`); a tap still picks it; a picked target off the view keeps its edge arrow (`OffView.kt`).
**Out of scope** (E2): towns' and flights' names pop the same way through `place`/`placeAround` and their held paths
(`PanoramaLayers.kt:162-164`, `:189-191`), but `place` moves a forced name inside `keepIn` (the pinned design the
owner ruled out): a follow-up line in the report.
**Owns:** `shared/.../horizon/SkyNames.kt`, `PanoramaScene.kt` (its KDoc `:28-29`, `:134`), `SkyNamesTest`,
`PanoramaSceneTest`; `LensView.kt` only for a helper; `docs/reference/android-panorama-view.md` (The names),
`docs/reference/android-debug-routes.md` (`/panorama`'s `shown`).
**Interacts with:** none in the wave (ADR 0083's pass 2 edits `LensView.kt` later; T514/T515's density follow-ups in
Later touch the same layout, not this filter).
**Done when:** unit tests: a name whose mark is 1 px off the left edge is still shown, its box crossing the edge, at
the same offset from its mark as on the view (as `SkyNamesTest:38` computes it); one a full box width off is gone; a
name placed left of its mark leaving at the right; behind the viewer (`project` null) gone; the least zoom (`shownAt`)
still applies. JSON (E5): `POST /panorama?drag=dx,0&steps=N` then `GET /panorama` at Rainier: one named peak is in
`shown` at every step while its box meets the plot, its box moves by the same px as `markX`, absent after; both edges.
Cost (E4): `sceneMs` (`last`, `max`, `builds`) and `frames.drawMsLast`/`drawMsMax` over a `drag=...&steps=N` gesture
before and after. Screenshots at each step across both edges; one devtool `panorama` PNG on `rainier-park` with a mark
just past an edge; `check` green. Size 0.3, Opus, lane B after T528.
**Checks:** `{"checks":[]}` (all in Done when).
**Status:** merged 2026-12-20 at b4e7b10e (Haiku runner and Sonnet judge, MERGE). Follow-ups: towns and flights still pop at the edge (`place`, `placeAround`); `sky-names` overlap count includes sliding names.

### T544. Water: the proposal squaring visible spans with ADR 0080's rows (no Gradle; run from D60)
**Goal:** the `proposal` skill, short: the survey's span capture in the long sweep (a class grid on each DEM
`MercatorWindow`, spans of bearing bin, angle low and high, class, distance; the ocean rule where the DEM is NaN) against
ADR 0080's prefix-max rows for draped lines; one mechanism or two, and how roads reuse the class read later. A Fable
critic; the coordinator writes ADR 0080's amendment (or a new ADR) from it, including ADR 0080's Deferred lines on
"rivers, lake shores" and option D's trigger [R3-10].
**Owns:** a new proposal in `docs/design/proposals/` and its critic review. **Done when:** the proposal, the review and the
ADR text on `main`. **Checks:** none.
**Status:** merged 2026-12-19 (a55ba455, from the D60 session); the critic's review is its review (proposal skill). Follow-ups: T545 to T548 follow ADR 0087 where the board text differs (the ocean rule covers only the no-tile case; the Horizon view records on its own 1 degree sweep; T545's raised-eye measurement).

### T545. Water, `shared`: the class grid, span capture, the class table (the idea's pass 1; after T529 and T544)
**Goal:** the idea's Plan pass (1) as T544's ADR settles it, the table holding water and the four land-cover classes
(`wood`, `wetland`, `rock`, `glacier`; land cover drawn only when asked). The capture runs at the eye the sweep is given;
heights come with wave 60's T532.
The ocean rule (NaN as 0 m) feeds the spans only: the returned tangent, distance, `reached`, `empty` and every drawn
skyline stay as they are (ADR 0080 item 1) [R3-2]. The table's colours come from the map style's land-cover and water
colours (the style source named in the report; `MapOptions.kt` holds groups, not colours), guarded by a parity test [R3-9].
If T544 settles on "one mechanism, ADR 0080's rows first", the coordinator re-sizes T545 and T547 moves to a later wave [R3-10].
**Owns:** a new `shared/.../horizon/SkyGround.kt` and its test, `dem/Horizon.kt` (`sweep`, `RayMarch`: an optional capture
argument; the 3, 10 and 30 km sweeps and their goldens untouched), `horizon/LayeredSkyline.kt` (capture in the long sweep),
`horizon/PanoramaScene.kt` (the spans on the scene, projected; after T529), `devtool/.../PanoramaCommand.kt` and
`PanoramaCommandTest.kt` (`--water`, `--classes`, `--reference`) [R3-1]; `devtool-commands.md`, `android-horizon-view.md`
(its section).
**Done when:** tests for a synthetic lake, a ridge hiding a lake, a lake below a summit and ocean; a test that the
`HorizonProfile` with capture on equals the one with capture off (angle, distance, reached, steps, empty) on the ocean and
ridge fixtures; `devtool panorama` at `fiordland` with and without `--water` printing equal skyline hashes; `devtool
panorama --water --reference` at `fiordland`, `table-mountain` and `rainier` (JSON spans, ms, class counts; the PNG viewed;
spans agree with the brute-force reference within the tolerance the report states; where no class source covers an area
the JSON says so and Rainier carries the check) [R3-3]; `./gradlew check` goldens unchanged.
**Interacts with:** T529 (`PanoramaScene.kt`, the names' layout over the same scene). **Checks:** (`SkyGroundTest` NEW,
holding the capture-on-equals-off case)
```
{"checks":[
 {"name":"ground-tests","run":["{wt}/gradlew.bat",":shared:jvmTest","--tests","*SkyGroundTest*","--tests","*HorizonTest*","--no-daemon"],"exit":0,"timeout":2400},
 {"name":"panorama-cmd","run":["{wt}/gradlew.bat",":devtool:test","--tests","*PanoramaCommandTest*","--no-daemon"],"exit":0,"timeout":2400}]}
```
**Status:** merged 2026-12-20 at d4258f48 (one Sonnet verifier, MERGE WITH NOTES). Follow-ups: the narrow-water lookup and the lookup's cost aloft, both in T546; `--classes all` differs from the reference in 5 of 360 bins (glacier in the first 20 m).

### T546. Water on the phone: both views drawn, the debug routes (the idea's pass 2, drawing half; after T545) [R3-7]
**Goal:** the idea's Plan pass (2), drawing: the `water` layer read with the peaks' tiles under the names purpose, no new
online read; `landcover` decoded only under `classes=all` (ADR 0080 item 3) [R3-11]; spans drawn between the ground fills
in the Panorama and the Horizon view alike (ADR 0080 item 5), faded toward the layer's grey, not the sky; `GET /panorama`
and `GET /horizon` `water`; `POST /panorama?water=1|0`, `?classes=all` and `?tint=` (the table's colours and fade set at
run time, so tuning needs no rebuild; debug only). The ramp's constants live here [R3-8].
**Fixture** [R3-3]: the emulator runs on the Rainier pack (`android-horizon-view.md`), so the frames are at Rainier
viewpoints where T545's JSON shows water (a lake below a summit, and the farthest water the pack reaches); `fiordland`
and `table-mountain` stay devtool-only unless the implementer finds a pack for them already in the cache.
**Owns:** `app/panorama/PanoramaPlot.kt` (`drawGround`, `PanoramaTints`), `PanoramaLayers.kt`, `PanoramaData.kt` (the
skyline's caller) [R3-1], `HorizonData.kt` (the tile read), the Horizon view's ground drawing (its file named in the
report), `PanoramaRoutes.kt`, `HorizonRoutes.kt` (end blocks); `tools/android-ui.py` (an end block);
`android-debug-routes.md`, `android-horizon-view.md`.
**Done when:** frames of both views at two Rainier viewpoints with water, and with `classes=all`; a `tint=` change seen in
a frame without a rebuild; timings of the sweep with and without water on the emulator. Frames aloft wait for wave 60's
height control [R3-4]. Single verifier (colours read by eye).
**Two of ADR 0087's deferred triggers, from T545's report** (the coordinator, 2026-12-20; size 1.2 to about 1.8): (1)
narrow water: within 30 km no span touched 61 to 86 percent of the water polygons in sight (mostly under 600 m wide;
fiordland 0 of 3), so build the Deferred "any water since the sample before" lookup at a rise in `SkyGround.kt`, and hold
ADR 0087's T546 prediction (at most 5 percent untouched at 30 km) at fiordland, table-mountain and rainier in the devtool
JSON. (2) The lookup's cost: 290 to 450 ms on the PC after the tile read at 2,000 m over flevoland (223,000 rises); measure
the lookup and merge after the tile read at 100 km on the emulator at the Rainier viewpoints; over 300 ms takes the
Deferred fallback as ADR 0087 states it (water to 30 km, the `range` reason), else none. Owns adds
`shared/.../horizon/SkyGround.kt` and `SkyGroundTest` (T545's, merged first).
**Interacts with:** T545, T548 (the setting gates the layer).
**Checks:** the scenario saves `GET /panorama` at the Rainier viewpoint to `{out}/T546-pano.json`:
```
{"checks":[{"name":"water-spans","run":["python","-I","-c","import json;d=json.load(open(r'{out}/T546-pano.json'));print(json.dumps({'ok':d['water']['spans']>0}))"],"path":"ok","equals":true}]}
```
**Status:** merged 2026-12-20 at c6758985 (one Sonnet single verifier, MERGE WITH NOTES). Follow-ups: water faint at the default fade (the Horizon view's band most); the lookup aloft (338 ms on the PC) to measure on a phone; `--reference` reads the bin's centre line only; `verify-task.ps1` runs the Checks before the scenario; ADR 0087's T546 prediction missed at table-mountain and Rainier (the record's sampling).

### T548. Water on the phone: the setting and its rows (the idea's pass 2, settings half; after T526 and T546) [R3-5, R3-7]
**Goal:** synced `skyWater`, on by default, following ADR 0080's `skyRoads` beside `horizonPeaks` and `horizonSun`
(`app/AppSettings.kt`); its rows in the Horizon view's Layers, the Panorama's Layers panel and the Sky list's toggles (ADR
0080 item 5); a "why no water" line (no map here, layer off, nothing in view); help text and T503 search keywords; a
`water` line in `/agree` (`app/AgreeRoutes.kt`, an end block).
**Owns:** `HorizonScreen.kt` and `SkyViewSections.kt` (the Layers row), `PanoramaScreen.kt` (the Layers panel),
`app/skylist/SkyListScreen.kt` (the toggle); end blocks in T526's settings list (`AppSettings.kt`, `SettingsSync.kt`,
`SettingsLayout.kt`, `SettingsPages.kt`, `SettingsRoutes.kt`, `AndroidControls.kt` ROWS, `controls.json`,
`SettingsRegistryTest`, `HelpRegistryTest`, `SettingsRoutesTest`); `AgreeRoutes.kt` (an end block); `tools/android-ui.py`,
`tools/a11y-baseline.json` (end blocks); `android-app.md`.
**Done when:** as T526: `SettingsRegistryTest`, `HelpRegistryTest`, `SettingsRoutesTest` pass with the row; `settings-mirrors`
shows it; the settings search finds it by its keywords; a11y frames at 1.0 and 2.0; the row in `features-sky` / `horizon`
and `panorama`; the strings in the report. **Interacts with:** T546, T526 (the settings files). **Checks:**
```
{"checks":[{"name":"settings-tests","run":["{wt}/gradlew.bat",":androidApp:testDebugUnitTest","--tests","*SettingsRegistryTest*","--tests","*HelpRegistryTest*","--tests","*SettingsRoutesTest*","--no-daemon"],"exit":0,"timeout":2400}]}
```
**Status:** merged 2026-12-20 at 9e265dcd (Haiku runner and Sonnet judge, MERGE WITH NOTES). Follow-ups: the paused and aloft lines unit-tested only; the debug `water=` route sets only the in-memory switch; water faint on the Horizon band.

### T547. Water: viewpoints, the sweep step, the shared ramp (the idea's pass 3; after T548)
**Goal:** the idea's Plan pass (3): the new public viewpoints in `areas.json` (a Lake Louise lakeside, a summit above Lake
Thun, an ocean coast, Moraine Lake hidden from Lake Louise as the negative case, a wide river from Crown Point), each
checked against the DEM; a new `sky-water` step appended to `FEATURES_SKY` (`tools/android-ui.py`) framing T546's
Rainier viewpoints, its time inside T528's ceilings [R3-6]; a `Use:` line on the distance-shading idea for the ramp (the
constants stay in T546) [R3-8]; deletes the water idea when nothing is left in it.
**Owns:** `areas.json` (new entries), `tools/android-ui.py` (an end block), the two ideas' files,
`android-horizon-view.md`. **Done when:** each viewpoint's `devtool panorama --water` JSON quoted (the hidden lake has no
spans); `sky-water`'s frames viewed. **Checks:** the implementer saves the hidden case's JSON to `{out}/T547-hidden.json`:
```
{"checks":[{"name":"hidden-lake","run":["python","-I","-c","import json;s=json.load(open(r'{out}/T547-hidden.json'))['water']['spans'];print(json.dumps({'ok':(len(s) if isinstance(s,list) else s)==0}))"],"path":"ok","equals":true}]}
```
**Status:** merged 2026-12-20 at 600039f7 (one Sonnet verifier, MERGE WITH NOTES). Follow-ups: T551 (the along lookup on unseen ground; ocean on Haystack Rock); the record's sampling misses a 1.5 km piece of Lake Thun from the Niederhorn; keep the viewpoints' PNGs with the report next time.

### T551. Water only where it is seen: the narrow-water lookup and ocean on rock (from T547's report; before the release)
**Goal:** two false-water cases on `main` since T546, found by T547: (1) the "water since the sample before" lookup
(`SkyGround.spans(along=)`, `TileClasses.waterIn`) marks water on ground no ray sees: from the Moraine Lake area at
15 km range, 11 spans with nothing in sight, 10 from the lookup (1 with `--no-along`); (2) at `cannon-beach` blue
columns climb Haystack Rock, a rise far above 0 m classed as ocean where the ocean polygon covers the rock. Fix both so
water is drawn only where ADR 0087 says (visible ground): the lookup reads only the stretch of a rise the ray can see
(the coordinator's reading of ADR 0087's Deferred item; the implementer states the rule), and an ocean rise counts only
within a few metres of 0 m (the tolerance stated, from the DEM's sea samples). Water is on by default in v0.1.59, so this
ships with it (the coordinator, 2026-12-20).
**Owns:** `shared/.../horizon/SkyGround.kt`, `SkyGroundTest`; `PanoramaCommand.kt` only for a JSON field the check needs;
`docs/reference/android-horizon-view.md` (its water section, after T547's edit).
**Done when:** tests for both cases (a lake behind a ridge between two samples gives no span; an ocean polygon over a
stack gives no span above the tolerance); `devtool panorama --water --reference` JSON at the Moraine Lake 15 km case
(at most the `--no-along` count), `cannon-beach` (no ocean span on the stack, the PNG viewed), and `untouchedTo30km` at
`fiordland`, `table-mountain`, `rainier` and `niederhorn` against T546's and T547's figures; `./gradlew check` green.
**Interacts with:** T546 (merged; the lookup), T547 (the viewpoints, `android-horizon-view.md`).
**Checks:** `{"checks":[{"name":"ground-tests","run":["{wt}/gradlew.bat",":shared:jvmTest","--tests","*SkyGroundTest*","--no-daemon"],"exit":0,"timeout":2400}]}`
Size 0.6, Opus; one Sonnet verifier (PNGs by eye, no emulator: shared and devtool only).
**Status:** merged 2026-12-20 at 0ca68f9b (one Sonnet verifier, MERGE). Follow-ups: one byte a rise for the hidden step's line of sight (win back the lost ponds; ADR 0087 item 3's budget); drop point hits on water above the eye; the 2 m sea tolerance close to cannon-beach's sea.

### T552. The Navigation card's water line meets 4.5:1 (from the closing sweep `sweep-20261220-w59`; before the release)
**Goal:** the closing sweep's `a11y` part is red on one new finding: `navigation-offroute:1.0`, contrast, "Water in # mi:
mapped spring" (the card's `WaterNext` line, `0xFF1F78B4` bold 14 sp; under 4.5:1 on the card as drawn; clean at font
scale 2.0). The line is T187's; this wave's routing changes put a spring ahead on the off-route screen, so it is in the
frame for the first time. Darken the line's blue until it passes 4.5:1 on the card's real background (keep it a water
blue, distinct from the shade line's `0xFF1E3A6E`); no baseline entry.
**Owns:** `androidApp/.../app/nav/NavOverlay.kt` (`WaterNext` only).
**Done when:** the ratio of the new colour against the card background read from the frame is stated; the `a11y` part's
`navigation-offroute` screen at 1.0 and 2.0 shows no new finding (`baseline.new` empty for it); the card PNG viewed;
`./gradlew check` green.
**Checks:** none.
Size 0.3, Opus; verification: a Haiku runner (`-Mapped -SweepParts a11y`) and a Sonnet judge. Then the counted rerun
(ADR 0024's amendment): `sweep-parts.py --range f231eda7..<main after T552> --red a11y,features-sky,update --rerun-of
out/sweep-20261220-w59` (features-sky red on its ceiling, 2711 s against 2700 s, after six emulator restarts at the 6 GB
line; update red on `real-api`, the live release check, read as network until the rerun says otherwise).
**Status:** merged 2026-12-20 at ebe25df1 (one Sonnet verifier, MERGE). Follow-ups: `test-hooks.js` takes 1900 to 3045 s and once hit the 3600 s ceiling in `check` on the second PC (split it, speed it or raise the ceiling); the card's Action blue (Recenter, Heading up, about 4.33:1) sits under 4.5 in the baseline on several screens.

### T549. Things to test this release reach the owner: `docs/operator/`, the notes' `to-test` block, the push (the owner, 2026-12-19; built beside wave 59, tied to none of its lanes)
**Goal:** the handoff's For the owner section was never seen, so a phone test (T527's crash fix) had no way to the owner. Adopt the base's `docs/operator/` with a test-on-the-phone entry kind (`Do:`, `Expect:`, `Release:`); the coordinator files one at a merge that needs a real phone (`wave` skill, Merge sequence); `tools/release-notes.py` writes the due entries into a `to-test` block at the top of the notes (none when there are none; the release deletes no entry); after publishing, the coordinator's `PushNotification` (version, the test items, the link), with GitHub's Releases watch as the push that always arrives. No in-app card (deferred until there are outside testers).
**Owns:** `docs/operator/**`, `.claude/project/where-things-live.md`, `CLAUDE.md` (the Where things live clause), ADR 0038's departure table, `.claude/skills/release/**`, `tools/release-notes.py`, `tools/test_release_notes.py`, `docs/reference/release-realism.md` (the notes paragraph and the notification line), `.claude/skills/wave/SKILL.md` (Merge sequence step 6).
**Done when:** `node .claude/hooks/queue-list.js operator --check` exits 0 and lists the seed entry; the notes script renders a draft with a `to-test` block from a sample entry and without one from an empty queue, and `--check` passes on each finished; `node .claude/hooks/test-hooks.js` green; `node .claude/hooks/policy.js --claude-check` passes; `./gradlew check --no-daemon` green.
**Checks:** `{"checks":[{"name":"operator-queue","run":["node",".claude/hooks/queue-list.js","operator","--check"],"exit":0},{"name":"release-notes","run":["python","-I","tools/test_release_notes.py"],"exit":0}]}`
**Status:** merged 2026-12-19 at 0dba0aef (one Haiku verifier, MERGE).

### T550. The PC's load, measured: a sampler and a launch gate in place of the fixed lane count (the owner, 2026-12-19; beside the lanes)
**Goal:** the owner, 2026-12-19, on the two-lane limit of this PC: "Are we sure about the 2 limit? ... much of this
memory may not be actively used and sit harmlessly in page. How would we measure or judge it? Could that be done in real
time?"; then "We can add it to this wave". The lane count (ADR 0057, ADR 0070, the 48 GB PC at two since 2026-12-12) is a
rule of thumb from incidents (wave 20 and 22: the Kotlin compiler out of memory, a boot stuck at 99.9% CPU; wave 28: 2 GB
free with eight agents), never measured against the resource that binds. A reading at 23:3x that night with T525's sweep
emulator and T529's verify `check` up: available 15.0 GB, pages input about 43/s, CPU 23% of 24 threads, queue 0; the
qemu process 7.7 GB working set of 8.8 GB private, the build's java 2.7 GB of 7.5 GB. Build `tools/pc-load.ps1`:
`-Watch` samples every 5 s (available MB, commit charge and limit, pages input/s, CPU %, processor queue, and per process
the working set and private bytes of qemu, emulator and java, with each java's command-line role where it reads it
without matching processes by name for any action) into a rolling file under `~/.dystopo/` (a day kept); `-Gate -CostGB
<n>` reads the last 10 minutes (or samples 60 s when no watcher runs) and prints one JSON object: `verdict` `launch` or
`hold`, `reasons`, the window's minimum available, maximum pages input/s, CPU and queue figures, and the peak a new lane
is assumed to add. The rule to measure, not to guess: launch when the window's minimum available less `CostGB` stays
over the sweeps' 6 GB pause line, paging stays low (the threshold from this task's own recording) and the CPU queue
stays under the thread count. Calibrate `CostGB` per lane kind from a recording: the peak working set a verify `check`
adds and a sweep emulator adds before its reboot. Report whether private bytes or the working set is the better reading
for the emulator guard's backstop and the sweep's reboot line (both read private bytes today); change neither here.
[no-check: the files T550 creates]
**Owns:** `tools/pc-load.ps1`, `tools/test_pc_load.py`, `docs/reference/pc-load.md` (new), its row in
`docs/reference/README.md`, the 48 GB PC's RAM row in `docs/reference/machines.md`. The coordinator edits the `wave`
skill's lane rule after the merge, from the report.
**Interacts with:** none in the wave (it reads the emulator locks' PIDs in `~/.dystopo/emulators/` and writes nothing
there).
**Done when:** `test_pc_load.py` (in `run-tool-tests`) judges recorded sample files: a quiet window launches, a window whose
minimum available less the cost falls under the line holds, a paging burst holds, the JSON shape fixed; `-Gate -CostGB 5`
prints one JSON object live [no-check: the files T550 creates]; a `-Watch` recording of at least 30 minutes while two lanes run (a verify `check` and a
sweep or emulator), its peaks quoted in the report with the gate's verdict at each, and the `CostGB` figures it gives;
`docs/reference/pc-load.md` states the rule and the figures; `./gradlew check --no-daemon` green, started only when
`-Gate -CostGB 5` says `launch`.
**Checks:** `{"checks":[{"name":"pc-load","run":["python","-I","tools/test_pc_load.py"],"exit":0}]}`
**Status:** merged 2026-12-20 at d3b774cf (one Haiku verifier, MERGE). Follow-ups: the sweep checks its reboot line only between steps (the emulator overshoots to 9.1 to 9.9 GB private); light `check` flags in verify briefs; the owner to identify a service java of about 8 GB.

