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
