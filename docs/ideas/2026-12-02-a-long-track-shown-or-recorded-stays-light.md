---
date: 2026-12-02
kind: bug
related: []
---

# A long track, shown or recording, stays light on the map and the main thread

The owner, 2026-12-02: "I clicked show on an older track and the app ground nearly to a halt. It's important we remain responsive and do things like loading on secondary threads, but memory or cpu flooding are still hard to avoid." Not reproducible.

An independent read-only check (2026-12-02, after the owner asked for one) read the code at 79eda248; suspects: no simplification anywhere (`TrackOverlay.features` sends every point of every shown track as GeoJSON, rebuilt in `show()`); while recording, `refreshUi` (`Tracking.kt`) copies all live points once a second through `trackFor(activeId)` and computes gaps over the copy (twice with the recording's profile open); `liveData` carries the whole recording to `setGeoJson` from the main thread up to twice a second; a long flight at 1 s adds about 36,000 points per 10 hours, so the cost grows each tick. Opening an old track while recording adds a full `store.track` read and its profile.

Plan shape (one pass, measure first): a synthetic 50,000-point track and a long replay, timing the refresh and overlay ticks; then a cached simplified geometry per track and zoom, a live line grown incrementally, live stats without copying points. Treat as a bug.

Plan: one implementer (Opus-class), measure first. Files: `androidApp/.../app/tracking/TrackOverlay.kt`, `Tracking.kt`
(`refreshUi`, `liveData`), the profile code they feed, and a pure simplifier in `shared` (Douglas-Peucker or
Visvalingam by tolerance per zoom, with a test: endpoints kept, error under the tolerance, 50,000 points in well under a
second). Step 1: a synthetic 50,000-point track and a long replay (`POST` the replay route in `docs/reference/`), timing
the overlay build and the once-a-second refresh on the emulator, written into the report before any change. Step 2: a
simplified geometry cached per track and zoom band (rebuilt off the main thread), a live line that appends instead of
rebuilding, live stats kept as running sums without copying points. Done when: `check` green, the timings before and
after in the report, the shown track looks the same in screenshots at z10 and z15 and the recording stays smooth through
a 10-hour replay. Out of scope: the stored track format, the profile chart's own sampling. No board task overlaps.
