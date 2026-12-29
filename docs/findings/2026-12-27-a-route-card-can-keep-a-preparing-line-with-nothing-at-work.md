---
date: 2026-12-27
status: open
area: android / routing
---

# Two gaps, read in the code and not seen on a device, in which a route card keeps a wrong line after its pieces are ready

## Question
The sweep of 74f3fef6 failed `route-build-notified`: could a user be left on "Preparing routes: 0 of 2 pieces" with nothing working on it?

## What was tried
The step's evidence and the code were read (`RouteSession.kt`, `RoutePlanner.kt`, `GraphBuilds.kt` at 2e187cd7). Nothing was run on a device.

## Result
- In the sweep the card was not stuck. The app answered with a route, most likely before the step began to look for the line; the step's reading is mended (T583a).
- Gap 1: a plan failed and its card waits for the pieces. They end, the app plans again, and navigation on something else starts in those seconds. When that second plan fails too, `planAgain` gives the new line to `change`, which does nothing while navigation runs, and its answer is not looked at (`RouteSession.kt:778`; `say`, 742, is the same). The old line then stays until a new plan replaces it.
- Gap 2: the pieces come while the disc at a route's end is being built. The plan goes on with the look-up it began with (`RoutePlanner.kt:794`, 853), and where no area build is awaited the card can say that part of the map was not prepared although it was.
- Not a gap: behind another build the count can stand at 0 for as long as that build runs. There is no time limit, but work goes on.

## Next
- Gap 1: when the card could not be changed, settle again later, as the branch for a route found does. Red test in `GraphBuildsTest`: `say` answers "not changed" and `later` must be called.
- Gap 2: show it with a test first.
- Both for wave 63 (the wave called 62 until 2026-12-29); neither stopped wave 61's merge.
