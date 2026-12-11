---
date: 2026-12-11
kind: bug
related: [../findings/2026-12-07-tilecache-await-ready-test-times-out-under-load.md]
---

# `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld` fails under load; neither fix has landed

Source: a chore agent (claude-sonnet-5-5) for the coordinator, from the finding `docs/findings/2026-12-07-tilecache-await-ready-test-times-out-under-load.md` (open; neither the test fix nor the production fix landed).

The test fails on the second PC under load, on `main` too: its 100 ms stall window (`c.waitStallMs`) outlives the gate opening, so `TileCache.awaitReady` reports a stall for a period already in flight. The finding proposes (1) the test restores `c.waitStallMs = TileCache.WAIT_STALL_MS` before `fg.activityStarted()`, as the sibling test does; (2) in production, a period that began with the walk held, or in which a hold ended, counts as progress (read `walkHeld` at the start of each period as well as the end: `if (now == seen && h == holdsSeen && !walkHeld && !heldAtStart) timeout`), plus a test case that opens the gate and delays the walker by a `walkHook` sleep over 100 ms and expects no timeout; (3) run the class alone, then with a second Gradle build running, one Gradle agent at a time. Files: `androidApp/src/test/.../online/TileCacheTest.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/online/TileCache.kt` (`awaitReady`, `pauseIfShut`).

Plan: one Opus-class implementer, the Android unit tests only, no phone.
- `androidApp/src/test/.../online/TileCacheTest.kt` `awaitReadyDoesNotTimeOutWhileTheWalkIsHeld`: restore `c.waitStallMs = TileCache.WAIT_STALL_MS` before `fg.activityStarted()` (as the sibling `aWalkThatStallsWithTheGateOpenStillTimesOut` does at its end).
- `androidApp/src/main/kotlin/.../online/TileCache.kt` `awaitReady` (about line 1050): read `walkHeld` at the start of each wait period too, and time out only when `now == seen && h == holdsSeen && !walkHeld && !heldAtStart`; keep the error text. Add a test: open the gate, delay the walker by a `walkHook` sleep over 100 ms, expect no timeout; the existing "stalls with the gate open still times out" test must stay green.
- Verify: the class alone, then again with a second Gradle build running (one Gradle agent at a time, ADR 0057); `./gradlew check`. Update the finding `docs/findings/2026-12-07-tilecache-await-ready-test-times-out-under-load.md` to its resolved status and delete this idea in the same pass.
- Out of scope: the gate's other timeouts and `pauseIfShut`.
