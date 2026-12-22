---
date: 2026-12-21
status: open
area: android / routing
---

# A map pack answers a route before a downloaded area that covers the same place

## Question

T559's verification ran `features-routes` twice at a24689b6: three steps red on a reused AVD, two of those three green on
a fresh one. Is that only test noise, or can a phone that holds packs and areas together show the same?

## What was tried

- Compared the two runs' `features-routes.json` and wave 59's closing sweep, and read `AreaRouting.select`.

## Result

- On the reused AVD the route asked while the area's graph was building was answered from layer `pack`: no "Building
  routes" line on the card and no second plan on the area's graph. On the fresh AVD it was answered on discs, then
  planned again on the area.
- The bike route of `route-avoided` was 11344.2 m on the reused AVD, 7465.4 m on the fresh one and in wave 59's sweep.
- `AreaRouting.select` answers an end from a pack whenever a pack covers it, before it looks for a downloaded area; it
  compares neither age nor detail. So a phone with an older pack beside a newer area can get the pack's route.
- Reproduced in the fix round: `rainier-wide` (the `two-maps` fixture, z8 to 13) switched on over the default pack turns the
  7465.4 m route into 11344.2 m, the red's figure exactly. The data differs, not the graph version; from the code, not
  traced, overlapping copies of a network join only at z14 tile borders. That the reused AVD held this pack is inferred.
- With that pack on and the default pack off, the route asked mid-build ends on `pack` and is not planned again.
- A pack's old-format graph rebuilds with no notification: nothing was owed at the opening, the first route rebuilt it in
  6.0 s, and it kept building at Home, against ADR 0071.

## Next

- The silent pack rebuild: changed on `task/T559` (2929a1fe), not merged yet.
- Open, a task of its own: one search should not mix two overlapping copies of a road network, and whether a newer or more
  detailed area should answer before a pack.
