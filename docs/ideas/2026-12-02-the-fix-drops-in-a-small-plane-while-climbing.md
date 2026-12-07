---
date: 2026-12-02
kind: bug
related: [2026-11-10-window-seat-mode-with-the-fix-moved-up-to-now.md, 2026-12-02-the-sky-plot-says-when-no-satellite-is-heard.md]
---

# The GPS fix drops in a small plane, perhaps while the height changes

Source: the owner, after a small-plane flight of 2026-12-02 (cloudy the whole way, so no visual check of the views).

The owner: "Even in the small plane we seem to lose fix... during times of elevation change? We're in flight mode on the track." Needs the diagnostic report (Settings, Report a problem) from the flight: fix ages by provider and the recorder's gaps against height. A cabin blocks less than an airliner, so a drop there is more likely the app's or the receiver's.

Plan: one investigation pass, one implementer (Opus-class); the deliverable is a finding (`docs/findings/`, described
generically, no place names) plus the fix if small. Needs the owner's diagnostic report from that flight and its recorded
track (the owner supplies them, kept out of the repo). Read both: fix age by provider (`androidApp/.../app/tracking/
LocationSource.kt`, `Tracking.kt`) and the recorder's gaps lined up against the climb and descent rate and the
reported accuracy; ask whether the drops fall on the fused provider (then a direct `GPS_PROVIDER` request while Flying is
the fix), on the receiver (nothing to fix; note it for the sky plot's words), or on the app's own gap rule or power
settings (fix it). If the dump lacks fix age by provider, add it (the window-seat idea's pass one adds the same).
Verify: a unit test for any rule changed; a replay with the gap pattern on the emulator. Out of scope: the sky plot's wording
(`2026-12-02-the-sky-plot-says-when-no-satellite-is-heard.md`).
