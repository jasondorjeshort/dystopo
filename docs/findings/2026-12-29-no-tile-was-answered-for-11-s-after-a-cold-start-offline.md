---
date: 2026-12-29
status: open
area: android / loopback server, cold start
---

# After a cold start offline, just after a transfer, no tile was answered for 11 s

## Question

In T586's two-phone run the receiver, started anew with its network off right after it got an area from the other phone, did not
come to rest at z15 over Longmire within 90 s. MapLibre's client had given up tiles after 10 s without an answer. That is mended (Result, last
paragraph). Why did the app answer none of them for so long?

## What was tried

The first red run: a debug build on an Android 15 emulator, a second emulator and other agents' work on the same PC. The phone's log and the thread times
(`GET /debug/cpu`) were saved; the request log and the pools' queue waits were not. The Result up to "Seen again" is read from these and from the code.

The same day, the same transfer and start eight times more, each time with the request log: once with the old 10 s client, seven times with the mended app. In three of the seven a separate
helper asked for the stacks of all threads (`kill -3`) 6, 9, 12 and 15 s after the start; in the third of these the runtime aborted while it wrote them (signal catcher thread), so there are
stacks of two starts.

## Result

**The silence.** The app's process started at 13:57:32. The first tiles were asked for at about 13:57:40.5 and answered from 13:57:41.9 on. From 13:57:42.8 to 13:57:53.7 no
request of MapLibre's succeeded. The view's tiles were asked for at its start, and between 13:57:52.2 and 13:57:53.3 ten of them timed out:
two contour tiles of z11, six of z15, and two map tiles of z14. Three contour tiles of z14, asked for after that, timed out at 13:58:05. The last tile came at 13:58:09.7.

**Map tiles too.** They come from the tile pool's eight threads, contours from the generation pool, so a full generation pool alone does not explain it. A map tile is
read from the phone's store and as a rule not computed. The exception is a tile with cliff lines, turned once by the elevation (`CliffTiles.orient`), inside the
request; whether the two had any was not looked at.

**Ruled out.**

- The app's server as a whole: its accept thread took the script's `/health` poll about every 0.5 s all through, and the poll was answered.
- The build of the routing pieces: it began at 13:57:51.8 at the earliest, 9 s into the silence. It ran 19 s and may have slowed what came after.
- A long stop for garbage collection: the collections' pauses were under 13 ms, one of 72 ms after the silence.
- The search for the other phone: its failed tries were at 13:57:38.9 and 13:57:53.97, on a thread of its own.
- The branch: `TileService.kt`, `LocalServer.kt` and `ContourCache.kt` are as on `main`. It was not reproduced on `main`.

**Not ruled out.** A PC short of memory: about three minutes before, it read back some 43,000 pages a second, averaged over a minute. Code compiled at first use: by the end of the run the
compiler's thread had used 6.3 s of processor time, the three busiest generation threads 11 to 13 s each, the busiest tile thread 10.6 s. A lock or
the store's first reading, which tile and generation threads share. None of these was seen at work in the silent seconds of the first run.

**Seen again: four of the nine starts.** The slowest of the first contour tiles took 13.9 s with the old client, where the map did not come to rest, and 12.1 and 12.7 s in two starts of
the mended app, where it did, after 12.2 and 12.8 s. In the other five they took 2 to 5 s.

**What the request log shows** (old client). Three contour tiles of the opening view, two of z14 and one of z10, took all three generation threads at once and held them for 13.4 to 13.9 s, though the
camera had left that view after 1.6 s: a contour tile once begun is finished. The new view's contours waited behind them, 13.5 s at most, and ten requests were given up by
MapLibre before a thread took them. When the first were done, others took 16 to 281 ms. So the generation pool was full, not stopped. The two slow starts of the mended app look the same.

**The slow map tiles** are the same three of z14 in every slow start: 7.6, 8.3 and 9.4 s with the old client, 5.4 to 9.9 s in the mended app, while a fourth beside them took 15 ms and elevation tiles
under 0.2 s (both old client). There they waited 0.1 s at most for a thread. A cliff line runs through that view, so it is probably the turning of cliff lines by the elevation. Not proven: no stack caught it.

**What the work is, as far as seen.** The stacks are of two of the quick starts. In three of the four dumps with contours at work, each running generation thread was decoding an elevation PNG in our own
Kotlin decoder (`Inflate`, `PngDecoder`); in the fourth all three were blending elevation (`DepthBlend.weights`). Once a generation and a tile thread waited for the lock of one open block
file (`BlockStore.reading`). That is computing with code just loaded, in a debug build, which the runtime does not compile ahead.

**Not proven.** That the 11 to 14 s are this same work: there are no stacks of a slow start. Why some starts take three times as long as others. Whether a release build or a phone does it: not measured.

**What it did to the map, mended in T586.** MapLibre's tile loader drops the request of a tile that timed out, so the map waited for ever. The app now gives
MapLibre a client that waits 120 s (`MapHttp.kt`). A silence like this one then makes the map late, not incomplete; the silence itself is not mended.

## Next

- Time the first contour tiles after a cold start in a release build, on a phone if possible. If they are slow there too: decode elevation with the platform's own decoder on Android, or stop
  a contour tile whose view is gone.
- For stacks of a slow start, use a run that does not count: `kill -3` can abort the app.
- `drawnS` in that script's output: a first view that takes over 10 s after the restart is this finding seen again without its harm.
