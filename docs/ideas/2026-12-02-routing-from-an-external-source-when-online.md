---
date: 2026-12-02
kind: feature
related: [2026-11-07-search-and-routes-find-nothing-outside-a-pack.md]
---

# Moonshot: routing from an external high-quality source when online, and the roads kept for offline

The owner, 2026-12-02: "When online is it possible to pull routing from an external high quality source? ... even using the app directly on the phone - we could avoid failure on those long road trip lookups, and find roads to download and add to our offline to make it reproducible later."

Wanted: when online, ask an outside routing service for the route (so a long road trip does not fail in the local planner), and keep the roads along the result as downloaded data so the same route can be made offline later. User-visible text names no other product; this note may. The service's terms and fair use come first (ADR 0074's rule); a free hosted service cannot be assumed.

Anchors: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/routing/RoutePlanner.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/routing/OffNetwork.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/routing/RouteSession.kt`; ADR 0073 (routes across areas) is the offline half this would feed.

## Open
- Licence of route geometry for storing; privacy of sending endpoints; whether it is wanted at all.

Plan: a proposal first (the owner, 2026-12-11: (a)): a survey agent then a critic, settling which hosted router, its terms for storing route geometry, whether endpoints may be sent, and the data flow, and first what is still missing after T472 and T457 route long trips from downloaded cells. Nothing built before the ADR.
