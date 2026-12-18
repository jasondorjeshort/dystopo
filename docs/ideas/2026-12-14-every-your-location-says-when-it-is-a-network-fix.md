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

Plan: one pass (Sonnet-class), built after the glance-view Plan it names, which supplies the wording and the source test
(a fix whose provider is not GPS, with its accuracy). (1) Share that helper: `RouteControls.kt`'s From line (around line
1222) and `app/horizon/SkyViewParts.kt`'s place line (around line 65) read it, so a network fix shows "Your location
(network, +/-400 m)" and a GPS fix is unchanged; a point within 50 m of the fix keeps "Back to here". (2) The route's
From text on `/route/from` and the sky view's `GET` report carry the same string. Verify: unit tests of the helper (GPS,
network with accuracy, none); the emulator with `POST /location provider=network`, frames of the card and the sky view
viewed; strings in the report (ADR 0031). Out of scope: the glance view, any change to which fix is used.
