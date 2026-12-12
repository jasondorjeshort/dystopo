---
date: 2026-10-13
kind: feature
related: []
---

# Online use should download automatically when zoomed in on an area

If the user dwells zoomed in on an area, fetch and keep topo (elevation and contours) and map
(vector) data for it without being asked; the same rule for maps and for topo. Online and offline
should blend without the user noticing.

Today: ADR 0025 principle 1 (everything on the phone is a cache in front of a source), the online
tile cache, and T75: pinned areas, corridor downloads, ahead-on-the-route prefetch and box
downloads the user starts by hand. A trip's "Download for offline" keeps a fixed corridor of 500 m
each side, z8 to z15 (`Trips.kt`); pinned areas count against `AppSettings.pinnedCacheMb` (ADR
0030). Nothing starts a download from how the map is being viewed.

## Open

- The trigger: zoom threshold plus dwell time, or repeated visits. Whether the result is cache
  (evictable) or a pinned area, and when a cache region is promoted to a pinned one.
- Data and battery guards: ADR 0023 says no Wi-Fi gates, so the steer is visible limits (a budget
  per day or per area, shown to the user), plus the low-battery mode.
- Size: how big an area one dwell fetches; uses the area manifest (ADR 0027, pinning and versions as amended by ADR 0030) so it is resumable.
- Routes: a route (planned or navigated) downloads a corridor around itself automatically, to a
  configurable distance. T75 prefetches ahead on a route being navigated; this makes it the
  default for saved and planned routes too, with the distance a setting.
- Feedback in the UI: a small indicator that an area is being kept, and a way to unpin.

Plan: the route corridor landed (T130: every trip keeps 1 km each side by default, `tripCorridorM`, counted against `pinnedCacheMb`), as the owner answered on 2026-10-23. What is left is the dwell box's short proposal, written as `docs/design/proposals/0055-dwell-box.md` with its critic's review beside it but never promoted: the coordinator takes the critic's objections, revises it against today's areas and wants model (ADR 0079), and writes the ADR (`adr` skill) or brings a reversal back as a Question; then one build pass.
