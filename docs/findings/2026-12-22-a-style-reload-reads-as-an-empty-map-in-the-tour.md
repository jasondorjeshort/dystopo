---
date: 2026-12-22
status: resolved
area: android / device tour
promoted_to: docs/reference/android-app.md
---

# A style reload between the tour's screenshot and its feature count reads as an empty map

## Question

T554's first verification tour failed one check: the offline step's `pacific-z3` read `water` 0 with 10 vector tile
requests. The tours on file read 4 with 5 requests, and the red one's screenshot shows the sea. Did T554's change (a render
job looks at the cache once more, `SharedRenders`' `kept`) do it?

## What was tried

Fresh API 35 emulators, `android-emu.ps1` then `android-check.py` as `verify-task.ps1` runs them, no server: two tours of the
branch and two of origin/main (983559cd). After three of the four, a probe in airplane mode: the same Pacific
view and its screenshot, then `POST /reload` while `GET /features` was read (three rounds a run).

## Result

- Not the branch: all four tours read `water` 4 with 5 requests, and the effect itself shows on origin/main (below).
- A reload asks for the view's tiles again: 8 requests for the view's 4 z3 tiles on origin/main. The red view's 10 for 5 is
  the same doubling, every one answered 200.
- For up to about a second after a reload `/features` counts 0 of a layer the map had just drawn, with `ready: true`: read
  at 0.41, 0.79 and 0.36 s on origin/main, 0.22 to 1.16 s on the branch, and 4 again after it. Not every round showed it.
- The app reloads its style by itself: the first round after the network was cut counted two style loads for the one asked
  for, on origin/main (10 to 12, in both runs) and on the branch (9 to 11). `OnlineService.refreshWhenRendered` does this once the renders a
  503 stood for are done; that it was this one is read from the code, not logged.
- The red run logged no style loads, so that a reload fell in its gap is inferred from the doubled requests, the drawn
  screenshot and the probe.

Fixed in `tools/android-check.py`: `world_views` reads the features again until the layers are drawn, at most 20 s, and
reports `styleLoads` before and after. A layer that never comes still fails.
