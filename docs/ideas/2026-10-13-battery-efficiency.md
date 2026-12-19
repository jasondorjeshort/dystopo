---
date: 2026-10-13
kind: feature
related: [2026-10-13-spoken-directions-and-detail-levels.md, 2026-10-29-terrain-matched-position-without-gps.md]
---

# Battery: a doctrine of highest efficiency, and a low-battery mode

Came up again: 2026-12-02, the owner: "I'm really concerned with escalating battery use when actually offline. This has always been a direct conflict in the 'move smoothly between online and offline' goal of the app. ... a 'low/med/high power mode' option may be the best start. When plugged in we want to do the work to build the data we use efficiently later when hiking - regardless of actual connection."

Decided 2026-12-02, the owner by multiple choice: "Measure first": one task measures what uses power offline (sky-view rebuilds, GPS rate, map redraws, the cache walk) on the emulator and from a diagnostic report, before any power-mode setting.

New: 2026-12-18, coordinator (claude-opus-5-5), the owner asked for a brainstorm and recorded it: will the battery last? The app compares the drain rate measured so far with the time left to the trip's back-by time and warns when the phone will die before the plan ends; it uses the measured rate and adds no power mode, so it fits "Measure first".

Battery use seems fine today. The doctrine is to keep it as low as possible, especially for long
offline days and week-long hikes or road trips. Method: measure and iterate in a test mode. Plus a
low-battery mode, switched on automatically when offline or under a battery threshold, or by hand.

Today: `docs/PLANNING.md` (design goals) says the app stays small in CPU, memory and battery with
enforced budgets, including the battery cost of GPS tracking; the release sweep checks doze
behaviour. There is no battery measurement harness in the sweep and no low-battery mode.

## Open

- A measurement mode: a scripted scenario (tracking with the screen off, navigation with the screen
  on, idle map) on a real device, reading battery stats (`dumpsys batterystats`, per-uid) over
  hours; emulators cannot give real numbers.
- What the low-battery mode changes: GPS interval and accuracy when stationary, no ahead-of-route
  prefetch or auto-download, cheaper rendering (no multi-direction hillshade, fewer labels, a dark
  style on OLED), the screen-on lock off, network polling stopped.
- Trigger: below a battery percentage, power-saver on, and/or offline; shown plainly, and the user
  can override.
- Related to the voice directions and auto-download ideas, which must respect it.

Waits: the owner, 2026-10-23: "measurement first on the owner's phone, then a short proposal for the mode, as recommended". The measurement tool landed (T131: `tools/android-battery.py`, `docs/reference/android-battery.md`). Trigger: the owner's run of it on their phone; then a short proposal for the low-battery mode on those numbers.
