---
date: 2026-12-02
kind: bug
related: []
---

# Flights crowd the map near a busy airport

The owner, 2026-12-02, sent a screenshot on the ground beside a large airport (place private) at z8.4 with Flights on: about sixty aircraft icons with call signs and route labels overlapping one another and the town names, the own position dot nearly hidden among them; the readout read elevation "?" while the position showed.

Wanted: thin the flights layer by zoom (labels only for the nearest or those aloft, ground traffic as small marks or hidden, labels yielding to place names), and keep the own position above it. The elevation "?" with a position shown wants a look (a last-known position without a fresh fix?).

Plan: one implementer (Opus-class). The layer already hides ground traffic below `AircraftRules.GROUND_MIN_ZOOM` (13) and
labels from `LABEL_MIN_ZOOM` (8) or while at most `LABEL_MAX_COUNT` (250) are in view
(`shared/.../aircraft/Aircraft.kt`, drawn by `androidApp/.../app/aircraft/AircraftLayer.kt`), so the screenshot (z8.4,
about sixty labelled) is the label rule failing: make labels a cap by zoom (a small count at z8, growing by zoom), the
nearest to the view's centre and the selected one first, aloft before ground; let the label symbols yield to place names
through the map's collision settings; draw the own-position layer above the flights layer. Separately find why the readout
shows an elevation "?" while a position shows (read `ReadoutEstimator` and the readout's last-known path; fix if small,
else a finding). Rule as a pure function in `shared` with a test from `AircraftFixtures` (sixty aircraft in one cell).
Verify with `POST /aircraft/replay` on the emulator near a busy public airport, screenshots at z7, z8.4 and z10 before and
after. Out of scope: new data, the ground-marks look. No board task overlaps.
