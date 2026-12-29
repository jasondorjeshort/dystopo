---
date: 2026-12-27
kind: bug
related: [2026-12-26-a-short-network-blink-pauses-a-download.md]
---

# One slow connect fails every tile that waits for the same server

Read in the code during the chain's sweep, not reproduced: a connect that takes over 3 s makes the app skip that
server for 5 s, and every fetch that waits for it then counts as failed. On a weak link one slow connect among many
can so leave a view on coarser tiles until something asks again.

Seen once on the emulator (2026-12-27, `two-maps`, check `T368:holdings-on`): 16 of 36 elevation fetches failed and the
point stayed on the coarser offline map. The likely trigger there was the test's own stub, whose queue took five
connections (inferred); it takes 128 now, so the test no longer meets the case by chance. The step keeps the fetcher's
`lastError` and `backoffSkips` when it turns red again.

To look at: whether the waiting fetches can stay queued through the 5 s and go out after it, and whether a view asks
again by itself for what failed. A stub that delays one connect by 4 s would show it.

Plan: one Opus-class pass, together with `2026-12-26-a-short-network-blink-pauses-a-download.md`. By reading: a tile the map got
no answer for is asked again by itself (`demFailed`, `stalledOsm`, `stalledDem`), but one fetched behind a coarser tile
(`OnlineTiles.startBehind`) that fails only leaves the set `behind` and waits until the map asks again; that fits the case above.
(1) `OnlineFetcher.noteUnreachable`: one failed connect does not mark a server down that has answered within the last 10 s; a
second in a row does. A server that never answered or is gone is marked as now, so an offline phone does not wait longer.
(2) Fetches behind that failed for want of the server are asked again once its mark is over, through `BehindRefresh`, at
most three times a tile and only for tiles still in view. They do not hold a thread or a permit through the 5 s: views and downloads share those.
Verify: `OnlineFetcherTest`: one slow connect among many, the others go out (red first); two in a row mark it; its
`unreachableServerBacksOffAndRecovers` holds; a test that a failed fetch behind is asked again and that the tries end; on the
emulator the T368 step of `tools/two-maps-part.py` with a stub that delays one connect by 4 s ends on the finer tiles.
Out of scope: the 3 s and 5 s themselves, and the public sources' own reader, which reports a failed connect only with no network.
Touches T583b (`OnlineFetcher.kt`) and T591 (the `two-maps` tools), open in wave 62: build after them. The removal idea
(`2026-12-26-the-ground-stays-coarse-after-an-area-is-removed.md`) changes `behind` too: one after the other, not side by side.
