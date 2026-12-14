---
date: 2026-12-07
status: resolved
area: androidApp / TileCache tests (timing)
---

# `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld` fails under load: its 100 ms stall window outlives the gate opening

## Question

`awaitReadyDoesNotTimeOutWhileTheWalkIsHeld` fails under load on the second PC, on `main` too (seen by T444h,
2026-12-05; the dated log calls it a 100 ms window in `TileCache.awaitReady`). What is the window, and what fixes it?
(The test lives in `androidApp/src/test/.../online/TileCacheTest.kt`, not `shared`.)

## What was tried

Read the test (line 474) and `TileCache.awaitReady` (`TileCache.kt` line 1046), `pauseIfShut` (line 221) and
`Foreground.walkGate`. No Gradle was run (the machine's memory belongs to the Gradle agent) and no code changed, so
the failure message was not reproduced; this is a reading of the code.

## Result

The test shortens the stall (`c.waitStallMs = 100`), waits until the walk is held, starts a thread in `awaitReady`,
asserts it is still waiting after 800 ms, then opens the gate (`fg.activityStarted()`) and requires the thread to
return within 10 s with no failure.

`awaitReady` waits on the ready latch for one stall period, then throws `TimeoutException` when, over that period,
`walked` and `holds` did not change and `walkHeld` is false at the check (line 1060). While the gate is shut,
`walkHeld` is true at every check, so the first part of the test is sound. The window is after the gate opens:

- `pauseIfShut` clears `walkHeld` as soon as the gate opens, before the walker files its next file.
- The waiter's period in flight (up to 100 ms) can end in that gap: `walked` is unchanged, `holds` is unchanged (the
  one hold began before the waiter's first read), `walkHeld` is false. That is a stall by the rule, and the thread
  throws "made no progress in 100 ms".
- The walker needs a thread wake-up, file reads and a `trimIfOver` before `readyLatch.countDown()`. On a quiet
  machine that is a few ms and fits; under load (a Gradle run beside it) it is longer than 100 ms. The test's
  `assertNull(failure, "returned once the walk was whole")` then fails.

The production rule is right for a real stall; the test's 100 ms is a hundredth of the real 60,000 ms
(`WAIT_STALL_MS`), so it makes a loaded machine look like a stalled walk. The sibling test
`aWalkThatStallsWithTheGateOpenStillTimesOut` needs the short stall and is not exposed.

## Next

1. Test: restore `c.waitStallMs = TileCache.WAIT_STALL_MS` before `fg.activityStarted()` (the sibling test does so
   at its end). `awaitReady` reads the field on every loop turn, so only the period already in flight stays short.
2. Production, small: let a period that began with the walk held, or in which a hold ended, count as progress, not
   a stall: read `walkHeld` at the start of each period as well as at its end
   (`if (now == seen && h == holdsSeen && !walkHeld && !heldAtStart) timeout`). That closes the in-flight gap
   without lengthening any real timeout. Add a case to the test: open the gate, delay the walker by a `walkHook`
   sleep over 100 ms, expect no timeout.
3. Run the class alone, then with a second Gradle build running, to confirm; one Gradle agent at a time.

## Resolved (T496, 2026-12-14)

Steps 1 and 2 landed: the test restores `waitStallMs` before the gate opens, `awaitReady` reads `walkHeld` at the start of each period (`heldAtStart`), and `awaitReadyDoesNotTimeOutWhenTheGateOpensLateInAHeldPeriod` opens the gate at the end of a period that began held. (A `walkHook` sleep cannot delay the walker before its first file: the hook runs after a file is counted and a stall after it is a real one; so the test times the gate instead.) Step 3: `TileCacheTest` 27 tests green alone and with a second Gradle build (`:shared:jvmTest`) running.
