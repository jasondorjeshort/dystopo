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
- Not shown yet: which pack answered (the AVD is deleted), and why its route is longer. The AVD came from a sweep cut off
  inside `two-maps`, so a pack left behind is likely, not proven.

## Next

T559's fix round reproduces it with a named pack over the Rainier area. Whether an area should win over an older pack is
a decision for after that.
