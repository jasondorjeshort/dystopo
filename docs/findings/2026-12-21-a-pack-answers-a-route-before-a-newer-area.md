---
date: 2026-12-21
status: resolved
area: android / routing
promoted_to: docs/reference/android-app.md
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

- The silent pack rebuild: fixed in T559 (6b7bf386).
- Two overlapping networks in one search: fixed in T578a (ADR 0089 item 11). Every map and area routes on one piece a map
  block, built from the copy picked for that block, so there is one network whichever holder answers. Measured on the
  emulator with the default map, the wide map and an area on: the bike route is 7465.4 m with the wide map on and off
  (v0.1.60 on the same data: 11344.2 m with it on), also in every one of 18 rounds asked while the old graphs were taken over.
- Whether a newer or more detailed area answers before a map is the pick's (T565b), the same for the drawn map and for routes.
- The wide map alone holds no way between the two ends ("not connected"): while old graphs still answer, the copy the phone
  would pick first answers in every block, or that refusal comes through.
- Seen on the way, not of routing: the pick counts an elevation tile the view left behind as the area's when it lies in the
  area's cells, and ranks it over the map's. Two such z13 tiles were about ten times smoother than the map's (one end of the
  bike route 783 m, by the map's tile 763 m), and the route's climb went from 334 m to 410 m with the same length.
