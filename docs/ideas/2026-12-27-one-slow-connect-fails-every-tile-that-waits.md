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
