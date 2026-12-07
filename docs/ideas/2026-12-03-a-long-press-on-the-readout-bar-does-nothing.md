---
date: 2026-12-03
kind: feature
related: []
---

# A long press on the readout bar does not open the figures

Source: coordinator (claude-opus-5-5), a wave close; offered and accepted by the owner; not sanity-checked.

T441: a long press meant for the map, landing on the readout bar above the route card, opened the figures full screen (`GlanceView.kt`: "Opened by a tap on the readout bar"), so the route's second end was never set. A hand near the bar's edge can do the same. Wanted: the bar opens the figures on a tap only; a long press on it passes to the map beneath, or does nothing. Above the bar: a mis-tap a user can meet today, on the route flow.

Plan: one implementer (Sonnet-class). The bug is still in the code: the bar's gesture is
`detectTapGestures(onTap = { Glance.show("bar") })` in `androidApp/.../app/readout/ReadoutStrip.kt` (about `:341`), and with no
`onLongPress` Compose reports a slow press and release as a tap, so a long press meant for the map opens the glance view
(`GlanceView.kt`). Change: give the bar its own press handling so only a quick tap opens the figures: add `onLongPress = {}` to that
`detectTapGestures` call (a long press is then consumed by the bar and does nothing; the idea allows "passes to the map or does
nothing", and doing nothing keeps the route's second end from being set by an accident on the bar), keep the semantics `onClick`
(`GLANCE_OPEN_LABEL`) so TalkBack still opens it, and keep the child mark's own tap first. Verify: a test of the press decision if it
can be a pure function, otherwise on the emulator `adb shell input swipe x y x y 800` (a long press) at the bar's bounds from
`GET /readout/glance` or the `readoutStrip` control shows `open=false`, a plain tap shows it open; `./gradlew check`. Out of scope:
forwarding the long press to the map (a long press on the map sets a route end; if the owner wants it passed through, that is a
follow-up Question), the glance view's own layout.
