---
date: 2026-12-01
kind: feature
related: [2026-11-10-window-seat-mode-with-the-fix-moved-up-to-now.md, 2026-11-04-areas-update-themselves-by-how-you-use-them.md, 2026-12-02-next-part-starts-without-38-taps.md]
---

# A flight's corridor as one download

Source: coordinator (claude-opus-5-5), the owner's brainstorm request after a release (v0.1.49-alpha, wave 52); offered and accepted by the owner; not sanity-checked.

Before a flight the look-down Horizon view (T408) has land and peak names only inside downloaded areas, so the owner
downloads areas along the route by hand (wave 52's owner action). One download for a flight would take two airports,
or a line drawn on the map, and fetch the areas under it at medium detail, sized before it starts and split into taps
where the public source's limits require (as a large area is today). The owner, 2026-12-01: "flights don't take a
straight line. We'd need research to find the corridor width or recover typical flight plans." So a research question
comes first: how far real routes stray from the great circle between two airports (airways, departure and arrival
procedures, winds), what corridor width covers most flights, and whether typical routes can be recovered from public
flight data (the flights layer's sources, docs/findings/2026-11-20-aircraft-layer-sources-and-display.md).

Question: how far should the flight corridor go, and in which shape? (a) a research pass first (recommended: the owner
asked for it and the width is unknown; one read-only agent, no code, writes a finding on how far real routes stray from
the great circle, what width at low detail covers most flights, and which public flight data may be read under its terms,
which is a new data flow and so yours after that finding); (b) build a fixed-width corridor between two airports now at
low detail, reusing the trip corridor code (`app/areas/TripCorridors.kt`, `CorridorOutline.kt`; T444f rewrites its asks
and T445 makes the polygon editor the one entrance, so a corridor drawn there is the natural shape), with the width a
guess and itinerary import left for later (the owner's "low res" and itinerary note, 2026-12-01, are taken in: ends and
dates from an imported itinerary, low detail, not medium); (c) not now, left at rest (the owner called the itinerary
part not a priority).

Answer: as recommended: a research pass first on the route width and the flight-data terms (the owner, 2026-12-11).
