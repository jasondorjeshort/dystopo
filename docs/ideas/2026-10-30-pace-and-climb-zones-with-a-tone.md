---
date: 2026-10-30
kind: feature
---

# Pace and climb-rate zones with a tone when you leave them

The readout strip (`androidApp/.../app/readout/`) computes speed, pace and climb rate per activity
with per-entry settings rows. Add a target band per activity (a pace range on foot or by bike, a
climb rate on a long ascent) and one tone or spoken line when the smoothed value leaves the band
for more than a set time, reusing T161's spoken line and T163's alert plumbing. A training feature
for people who use the app for fitness as well as navigation. Open: whether the band is one more
row per entry or a separate "training" page; nothing in the hiking apps surveyed does this, so the
benchmark pass would look at running and cycling apps instead.

Use: 2026-12-11, coordinator brainstorm (claude-fable-5-2), accepted by the owner at medium-high priority: an altitude line, the same target and tone on the elevation entry, sounding when you cross a height you set (a traverse, a turn-back height in cloud).

Plan: one Opus-class pass (the owner, 2026-11-11: as recommended; the readout bar it waited on is built). A `target=<lo>..<hi>` option on speed and climb in the per-activity readout values (`readout/ReadoutSettings.kt`, synced as `readout.<activity>.<entry>`), off by default, no separate page; the check in `shared/.../readout/` on the smoothed value, out of band for a set time (default from an ADR 0039 survey of running and cycling apps), then one tone through `nav/NavDevice.kt` and an optional spoken line, at most once a minute; `GET /readout` › `target`; `devtool readout --gpx` tests it on the replay.
