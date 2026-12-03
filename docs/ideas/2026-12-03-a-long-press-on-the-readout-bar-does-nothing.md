---
date: 2026-12-03
kind: feature
related: []
---

# A long press on the readout bar does not open the figures

Source: coordinator (claude-opus-5-5), a wave close; offered and accepted by the owner; not sanity-checked.

T441: a long press meant for the map, landing on the readout bar above the route card, opened the figures full screen (`GlanceView.kt`: "Opened by a tap on the readout bar"), so the route's second end was never set. A hand near the bar's edge can do the same. Wanted: the bar opens the figures on a tap only; a long press on it passes to the map beneath, or does nothing. Above the bar: a mis-tap a user can meet today, on the route flow.
