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

One red run, not repeated: a debug build on an Android 15 emulator, a second emulator and other agents' work on the same PC. The phone's log and the thread times
(`GET /debug/cpu`) were saved; the request log and the pools' queue waits were not. All below is read from these and from the code.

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
the store's first reading, which tile and generation threads share. None of these was seen at work in the silent seconds.

**What it did to the map, mended in T586.** MapLibre's tile loader drops the request of a tile that timed out, so the map waited for ever. The app now gives
MapLibre a client that waits 120 s (`MapHttp.kt`). A silence like this one then makes the map late, not incomplete; the silence itself is not mended.

## Next

- The next time: `not-drawn.json`, which `tools/android-two-phones.py` now writes (each request's time, the pools' queue waits, the tiles' last answers), and the
  stacks of the tile and generation threads, taken while nothing is answered. The script does not take the stacks yet.
- `drawnS` in that script's output: a first view that takes over 10 s after the restart is this finding seen again without its harm.
