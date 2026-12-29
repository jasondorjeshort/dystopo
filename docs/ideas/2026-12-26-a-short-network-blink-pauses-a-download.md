---
date: 2026-12-26
kind: bug
related: []
---

# A short network blink pauses a whole download

Source: coordinator (claude-opus-5-6), from T574's device turn (seen once with a request log, on an emulator) and by reading the code.

A download that began in the second Android moved from mobile data to Wi-Fi ended after 482 ms with "The download paused:
the network stopped answering." 48 tiles had failed and no request had reached the server. No tile was lost. The next
automatic try was logged as 598 s away.

The cause, from the code: one failed connection marks the server as down for 5 s or more (`noteUnreachable` in
`OnlineFetcher`); every tile asked for in that time fails at once, without a request; 48 failures in a row (`STALL_TILES`)
end the run. The rule is as old as T151 and is in the released app too (read there, not seen).

Not proven: an earlier run of the same step stopped after 87 tiles, with 79 failed, and had no request log.

Mend, to decide: a tile skipped while the server is marked down does not count towards the 48; the run waits the mark out,
tries again a few times, and only then pauses.
Test: a server away for 2 s in the middle of a download, which then ends whole without a pause; a server away for good, which
still pauses within a stated time.

Plan: one Opus-class pass, together with `2026-12-27-one-slow-connect-fails-every-tile-that-waits.md` (the same rule in the
same file). (1) `OnlineFetcher`: an answer given while the server is marked down (`downUntil`, both places that count
`backoffSkips`) says that no request was made and how long the mark still lasts, as a field of `Fetch.Unavailable`. (2) In
`Reconciler.kt`, `ask`: such an answer counts neither towards `STALL_TILES` nor `MAX_FAILED_TILES`; the thread waits the mark
out and asks for the same tile again. A stop or a cancel ends the wait at once. (3) The whole pass waits at most 60 s in a row
without an answer from the server; then it pauses with the same words as now. That covers marks of 5, 10 and 20 s and is still
short for someone watching. Failures of real requests count as they do now.
Verify: `OnlineFetcherTest`; `ReconcilerTest`, a server away for 2 s (the pass ends whole, red first), one away for good (pauses
within the 60 s and the time of the last tries), a cancel during the wait; the present stall tests hold; a step in
`tools/areas-part.py` with a stub away for 2 s in the middle of a download.
Out of scope: the times of the automatic tries (`ResumeCheck.BACKOFF_MS`), and the earlier run with 79 failed tiles, unproven.
Touches T583b (`Reconciler.kt`, `OnlineFetcher.kt`) and T585 (`Reconciler.kt`), open in wave 62: build after them.
