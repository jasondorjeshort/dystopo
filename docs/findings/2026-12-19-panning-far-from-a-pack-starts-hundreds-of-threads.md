---
date: 2026-12-19
status: open
area: android / direct sources (threads and heap)
---

# Panning far from any pack started hundreds of threads; bounded pools fix the burst, the heap half stays open

## Question

Issues #36 to #38 (v0.1.57-alpha): panning with no pack under the view slows the phone and ends in a crash. T527
asked why the thread count climbs, whether bounded pools fix it without losing tiles or time, and what holds the
heap at the peak.

## What was tried

- Emulator: API 35, 3 GB RAM, the app's heap 576 MB (`largeHeap`), and the same at 128 MB (`dalvik.vm.heapsize`).
  No packs, direct sources (`POST /settings?server=`), `pm clear` before every run.
- The repro script was kept in the task's `out/`. Its runs:
  - Mont Blanc z12: pan 0.05 deg every 0.5 s, 20 times.
  - Glacier z13: 40 steps, switching to Panorama and back every 5 s.
  - Bonneville: z10.5 to z14 in 0.5 steps, a 20-step pan at z14, then Panorama and back.
  - rainier-park z12 cold: T88's time to idle and time to first contours.
  - A corridor download at Paradise, then a phone pack build.
- Every run sampled the process threads (`/proc/<pid>/task/*/comm`) about once a second, counted blocking-GC waits in
  logcat, and read `GET /online` `direct.pools` (the counters this task added).
- `debuggerd -j` (root) at pan step 15; `am dumpheap` at the Bonneville pan's peak, read with `hprof-conv` and a
  dominator pass.
- A first sampler read the heap with `dumpsys meminfo`. That makes the app run an explicit GC on each read (one
  `Explicit concurrent mark compact GC` per sample), and those made nearly all the "Waiting for a blocking GC" lines at
  576 MB. The figures below come from runs without it.

## Result

**Cause.** `DirectSources` had two cached pools without a bound (`direct-contour-dem`, `direct-request`). In-flight
renders were a map of `Lazy`, so every waiter held a thread. A synthesis also blocked a pool thread on tasks in the
same pool. In the trace at a Mont Blanc pan peak, 337 `direct-contour-dem` and 47 `direct-request` threads were alive:
- 320 sat idle in the cached pool's keep-alive.
- 6 were parked on another thread's `SynchronizedLazyImpl`.
- 7 were in `CompletableFuture.get` on tasks of their own pool.

**Fix (T527).**
- `direct-request` has 16 workers. The count behind it: a cold rainier-park z12 view asks for at most 11 requests at
  once and 4 contour windows, in each of six runs. T88 had found six waiting requests starved a view, and the fetcher
  allows 48 in flight.
- `direct-render` has 10 workers (the render permits).
- The queues never refuse. A render is a leaf shared by its askers, and a blocking caller renders on its own thread.
- Detail: `../reference/android-online.md` › The pools.

Before and after, per run (576 MB heap unless marked):

| Run | Threads, peak | `direct-*` peak per pool | App heap peak, MB | DEM / contour 503s |
|---|---|---|---|---|
| Still camera, Mont Blanc z12 | 268 → 188 | contour 95, request 13 → render 7, request 16 | 219 → 156 | 12/7 → 12/7 |
| Mont Blanc pan (7 runs each) | 417–614 → 191–204 | contour 216–394, request 24–62 → render 10, request 16 | 299–448 → 230–355 | mean 30/19 → 17/14 |
| Glacier with switches | 413 → 218, 219, 218 | request 186 → 16 | 208 → 221–310 | 16/14 → 21/14, 15/15, 26/11 |
| Bonneville (7 runs each) | 370–650 → 207–221 | contour 140–346, request 53–112 → render 10, request 16 | 317–576 (mean 447) → 225–458 (mean 306) | mean 9/8 → 9/6 |
| Mont Blanc pan, 128 MB heap | 618 → 193 | contour 384 → render 10 | 138 → 128 | 81/49 → 20/21 |
| Bonneville, 128 MB heap | 603 → 211 | contour 347 → render 10 | 129 → 129 | 15/15 → 4/6 |

- **Blocking-GC waits** at 128 MB: Mont Blanc 563 → 28, Bonneville 308 → 84. At 576 MB without the sampler's
  explicit GCs: 0 to 7 before and 0 to 2 after.
- **Threads** at the first sample were 106. With the pools at their bounds the rest is the loopback server's wait pool,
  OkHttp and the UI.
- **rainier-park z12 cold** (three runs each):
  - Idle: 20.2, 12.2, 15.2 s → 14.9, 17.4, 14.8 s.
  - First contours: 14.4, 7.5, 10.7 s → 10.9, 12.8, 10.9 s.
  - Within the spread both ways.
- **Download:** the corridor gave 836 of 836 tiles before and after. The phone pack build gave 3 DEM tiles and 12 of
  12 sharpened before and after.
- **Reloads** after rendering, counted 2 minutes after the pan:
  - Mont Blanc: 2, 2 → 1, 2.
  - Bonneville: 1 → 1.
  - Glacier: 1 → 1.
  - Read at the pan's end instead, the counts miss a second reload that both builds make for tiles answered 503 near
    the end.
- **At rest** the Mont Blanc and Glacier views match their warm-cache screenshots, in both builds. Every contour tile is
  there.
- A request whose tile is out of view when its turn comes is dropped. At first only the visible bounds counted. One
  tile at the view's edge was dropped and then asked for again 2 s later, so its neighbours count now.
- `debuggerd -j` after the fix:
  - The 16 request and 10 render threads were idle on their queues.
  - Two sharpen threads (a pool of 4) waited on a render another thread was running.
  - No pool thread waited on a queued task.

**Heap at the Bonneville peak (before the fix).** The dump held 136 MB: 118 MB reachable, 17 MB of unreachable
`float[]`. The top retained classes:
- `sources.elevation.DecodedBlocks`: 69.3 MB. Its `LinkedHashMap` holds `float[]` blocks under the ledger's
  `decodedCapBytes`, 72 MiB.
- `app.online.DirectSources`: 8.6 MB, through a `ConcurrentHashMap` of `tiles.DemPyramid` (4.0, 2.5 and 2.0 MB; each
  pyramid's tile cache is bounded).
- `class sources.elevation.Geoids`: 2.7 MB (offsets 3.6 MB with the shared ones).
- `class sources.elevation.SourceIo` → `TiffPool`: 1.2 MB.

The guard's ledger in the same run:
- `peakHeapBytes` was 405 MiB in one burst of 101 renders.
- `heapWaits` 0, `trims` 0, `committedBytes` 0 at the end.

So the retained heap is the bounded caches, and the 405 MiB peak was short-lived per-render arrays. Thread stacks are
native memory and are not in the dump. Nothing named in the dump is unbounded in this path, so nothing more was bounded
here. `DemPyramid.window` now allocates its array after `covers()`, which may wait on fetches.

## Next

- The heap half stays open. The emulator never ran out of memory before or after, at 576 MB or 128 MB, so it cannot
  confirm the phone's crash is gone.
  - The next release's diagnostics file carries a `direct` section: threads, the peak per pool, the queues and the heap
    peak.
  - Read it from the owner's phone after the same pattern. If the heap still runs out with the threads bounded, take a
    dump on the phone at that peak.
- 2026-12-23, the owner on v0.1.60-alpha, after panning far from any downloaded area: "No freeze. Will keep watching." No
  diagnostics file was sent, so the threads and the heap peak on the phone are not measured yet; issues #36 to #38 stay open.
