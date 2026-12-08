---
date: 2026-12-07
kind: bug
related: [2026-12-01-a-recorded-flight-replayed-through-the-look-down-view.md, 2026-11-20-horizon-view-from-another-place-and-saying-where-it-is.md, 2026-12-01-towns-below-named-in-the-look-down-view.md]
---

# Flights and the sun below you in the look-down view, and a grayed button says why

Source: the owner, 2026-12-07: "In horizon view, satellites sun and flights are all grayed out. Why is that? Clicking on
them should tell you. This is a major UI failing." The cause was the look-down view (T408), and then: "Should be able to
see flights below me though", and of the sun: "and...sometimes the sun. No need to gray it out anyway."
**Earmarked for wave 57** (the owner, 2026-12-07: "earmark it for the next wave (57)").

What the code does now (read 2026-12-07):

- Looking down, `HorizonPlace.layers` (`shared/.../horizon/HorizonPlace.kt`) turns Satellites, Sun and Flights off and
  `HorizonPlace.disabled` grays their buttons, on the reasoning that all three stand above the level. Aircraft below a
  flying phone and, near sunrise and sunset, the sun below its level (about 3° down at 10 km) are real and hidden.
- A disabled button in `LayerToggles` (`app/horizon/SkyViewParts.kt`) is `clickable(enabled = false)`: a tap does
  nothing and, looking down, nothing on screen says why. At a chosen point a line under the row says
  `HorizonText.MOVED_LAYERS`, but the button itself is still dead.
- `HorizonFlights.of` already works out a negative elevation for an aircraft below the eye
  (`AircraftGeo.elevationAngleDeg`), so the numbers exist; only the gate drops them.
- `HorizonRoutes.kt` (`GET /horizon`, the `flights` block) gates on `HorizonPlace.layers(..., moved)` without `down`.

Plan: (the owner, 2026-12-07, agreed in chat) one implementer pass (Opus-class), wave 57.
1. **Flights looking down:** the button is enabled and the layer draws the aircraft below the level on the flipped plot
   (dots, tails, names, a tap opens the flight card as looking up). Aircraft above the level stay on the looking-up view.
   Check that the plot's mapping and `HorizonFlights.hiddenByTerrain` hold for a target below the eye (an aircraft
   behind a ridge seen from above); fix and test in `commonTest` if not.
2. **Sun looking down:** the button is enabled; the sun and its path draw where they stand below the level. With the
   layer on and the sun above the level, a short line says so (wording to the implementer, for example "The sun is
   above you: see Looking up"), not a gray button.
3. **Satellites** stay disabled looking down. Every disabled button, in every sky view (Horizon, the Panorama's
   `LayersPanel`, the Sky list), still takes a tap and says why in place, by its case: looking down ("Satellites show
   only when looking up"), at a chosen point ("Satellites and flights show only at your location"), both when both
   apply. The button stays muted; `semantics` gives the reason to screen readers.
4. **The Overhead sky range** (`SkyRange.OVERHEAD`, 45° and up) mirrors looking down: 45° and more below the level.
5. `HorizonPlace.layers`/`disabled` and their tests (`LookDownTest`) change with it; `GET /horizon` passes `down` and
   reports the reasons; `docs/reference/android-horizon-view.md`, the `horizon.look` help text, the KDoc atop
   `HorizonRoutes.kt`.

Verify: `check`; on the emulator, a simulated flight (Replay or a set fix and altitude, Flying) with aircraft in the
feed below and above, one behind terrain, and a sunset time (`POST /horizon?date=` or the clock) where the sun is a few
degrees below the level; screenshots of the look-down plot, a tap on the grayed Satellites button and its message, the
same at a chosen point, viewed.

Overlap: `HorizonScreen.kt` is held in series by wave 56 (T469 `viewFrom`, T470 the gear), and T469 may touch
`HorizonPlace.kt`: this builds after them, which wave 57 is. The recorded-flight replay idea would use this layer.
