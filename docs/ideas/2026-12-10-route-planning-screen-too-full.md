---
date: 2026-12-10
kind: bug
related: [2026-12-02-the-flying-chip-and-panels-that-stack.md, 2026-12-07-download-around-offered-for-a-place-already-held.md]
---

# With a route on the card the map is a quarter of the screen and the route is hidden

The owner, 2026-12-10, on v0.1.56-alpha, a long drive from a held area to an end with no download: "once all this is
on the screen it's too much" (a screenshot, not kept: it names a private place). Tentatively wave 57; the owner:
"there may be higher priorities".

Seen in the screenshot (phone width): the left column stacks six items (the search box, "Download around <place>",
"Search needs an offline map or a downloaded area here; this view has map tiles only", "Offline maps ›" with its ?,
"Online · viewed earlier", "Download this area"), two of them download offers for nearly the same place; the right
column's Waypoint, Tracks and Routes chips, Routes over the route's end mark; the live readout (elevation, climb,
speed, course); the route card over about half the screen: the summary, "Based on typical driving speeds", two
caveat lines on the approximate middle and the straight end, From and To, "Show 47 directions", the mode chips, the
drive caveat paragraph already cut off and scrolling, Go, Save, Fit, Clear and the menu. The map keeps about a quarter
of the height and most of the route is under the overlays.

Wanted (one implementer, Opus-class; built in alpha and shown with screenshots and the new strings, ADR 0031):
(1) while a route card is open the left column folds to the search box (the offers and status lines return when the
card closes); (2) the card opens compact: the summary line, one "Approximate between the detailed ends" line with an
info tap holding the caveats, the mode chips, Go and Save; the drive caveat paragraph moves behind the card's ?; a drag
up shows the rest; (3) the readout hides while planning unless moving; (4) Fit frames the route in the map area the
overlays leave free, so neither end sits under a chip. Interacts with T470 (the Settings chip leaves the map's top
row) and with the "Download around" idea (the duplicate offer). Check at phone width, at large text and at 720 dp.

Plan: one Opus-class implementer, about two tasks' size, after wave 57's route-build task (both edit the card in `RouteControls.kt`: that task its build line, this one the layout) and after the download-around idea's pass (both edit the left column in `SearchOverlay.kt`); it may split at launch into (1)+(2) and (3)+(4).
- `androidApp/.../search/SearchOverlay.kt`: with a route card open the left column folds to the search box; offers and status lines come back when the card closes.
- `androidApp/.../routing/RouteControls.kt`: the compact card of item (2), the caveats behind one info tap and the card's ?, a drag up for the rest; Fit (item 4) frames the route inside the map area the overlays leave free (their measured insets, not fixed margins).
- The readout's composable (item 3): hidden while a card is open and the phone is not moving.
- Verify: `./gradlew check`; emulator frames of a long drive and a short walk on public areas (Rainier, Mont Blanc) at phone width, large text and 720 dp, before and after, with the share of the map left visible and both route ends clear of every chip; new `tools/android-ui.py` frames and the a11y baseline updated; strings and screenshots in the report (ADR 0031).
- Out of scope: the directions list itself, the mode chips' set, the Settings chip (T470), the download offer's wording (its own idea).
