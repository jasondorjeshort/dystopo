---
date: 2026-12-14
kind: feature
related: [2026-12-13-a-network-position-ends-a-gps-gap-every-20-s.md]
---

# Every "Your location" says when it is a network fix, not only the glance view

Source: coordinator (claude-opus-5-5), a triage; offered and accepted by the owner; not sanity-checked.

The glance-view Plan (`2026-12-13-a-network-position-ends-a-gps-gap-every-20-s.md`) names the source when the position
is not GPS. The same position is shown elsewhere as plain "Your location": the route's From line
(`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/routing/RouteControls.kt`) and the place line of
the sky view (`app/horizon/SkyViewParts.kt`). A network fix can be hundreds of metres off, so a route from it, or a
horizon read from it, should say so ("Your location (network, ±400 m)"), the same wording as the glance view.
