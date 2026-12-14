---
date: 2026-12-13
kind: feature
related: [2026-12-11-a-loop-from-here.md, 2026-10-13-route-waypoints-and-reroute.md, 2026-12-11-a-been-there-index.md]
---

# Follow a named trail: search finds it whole, and the app offers it in day stages

Source: coordinator (claude-fable-5-2), the owner asked; offered and accepted by the owner; not sanity-checked.

The tiles already carry the hiking route a trail belongs to (`route_name`, `tilebuild/PROFILE.md` line 171; the
relation is attached to its member ways in `tilebuild/.../OutdoorsProfile.kt`), but nothing in the app treats a
named trail as one thing. The idea: search finds a long trail by name (the Wonderland Trail around Rainier, say),
the app joins its pieces into one route with its length, profile and time, and offers it cut into day stages at
camps or at a chosen daily distance or climb.

Lever: the data already ships, and a named trail is what people plan a trip around; the route card, the profile,
the paper sheet and the download corridor all follow once it is a route.

## Open
- Joining the member ways in order from tile data alone (gaps, branches, alternates, a trail cut by a pack's edge),
  or a relation table written by the map build.
- Where a stage may end: mapped camps, any junction, or the user's own points.
- A trail longer than the downloaded area: what the card says, and the corridor download.
