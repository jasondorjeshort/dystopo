---
date: 2026-12-02
kind: feature
---

# Recenter on a flight zooms in too far; a fourth recenter option

Decided 2026-12-02, the owner by multiple choice: "Keep your zoom": while Flying (and generally) recenter keeps the current zoom unless zoomed in past street level, and zooming out afterwards stays locked on the position; long press unchanged. The fourth option waits.

The owner, 2026-12-02: "A fourth recenter option ... the small bullseye recenter button on the map ... Short vs long press? Depends on how zoomed out you are? A different default zoom level to go to in flying vs hiking? Needs research. I am otherwise happy with the 3 button system, but every time I recenter it zooms in too much on my flight, and then (maybe a different issue?) zooming out loses the focus."

Seen: a tap on the bullseye zooms to the close zoom, too close at flight speed; and after zooming out the map no longer stays on the fix (possibly a separate bug: check whether follow drops on a pinch).

Anchors: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/controls/Recenter.kt` (the close zoom `AppSettings.recenterZoom`; "a tap never zooms out"), `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/controls/RecenterButton.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/controls/MapOrientation.kt`. Options named: short versus long press; depend on the current zoom; a zoom per mode (Flying versus hiking). Needs a survey of how other apps do it (`benchmark.md`).

## Open
- The zoom-out losing focus may be its own bug; reproduce first.

Came up again: 2026-12-02, the owner, after a flight: "With the recenter button. First recenters with no zoom change, second click takes you to default zoom. I think. A bit awkward for the 1 and 2 button forms. I still think there should be different 1 2 3 and 4 button forms." (the earlier discussion is in the bug-wave session's logs, which the owner will bring).
