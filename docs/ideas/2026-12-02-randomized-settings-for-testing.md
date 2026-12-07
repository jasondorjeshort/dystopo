---
date: 2026-12-02
kind: chore
related: []
---

# Randomized settings, a debug route for testing unusual combinations

The owner, 2026-12-02: "a 'randomize settings' click could let me or an agent debug different combinations to see issues. Normally I'm on (mostly) all the same settings."

An independent read-only check (2026-12-02, after the owner asked for one) read the code at 79eda248: feasible now: settings have one definition (ADR 0053), `GET /settings/layout` lists them, `POST /settings` sets them. Shape: a debug route such as `POST /settings/random?seed=` that logs the seed and can restore, run by a sweep part against the layout and crash checks (pairwise or random configuration testing). Not a user setting; never writes synced keys on the owner's own devices. Small.

Plan: one implementer (Opus-class). `POST /settings/random?seed=<n>[&restore=1]` in
`androidApp/src/main/kotlin/.../app/SettingsRoutes.kt`, debug builds only (the route's KDoc and the list in `Routes.kt`
and `docs/reference/android-debug-routes.md` name it): it draws every plain (non-synced) setting's value from the
layout in `app/settings/SettingsLayout.kt` (each setting's declared choices or range) with `java.util.Random(seed)`,
sets them through the same path `POST /settings` uses, logs the seed, and returns the seed and the changed keys as
JSON; `restore=1` puts back the values it saved. It never touches synced keys or the sync server's settings. A
sweep part `settings-random` (an end block in `tools/android-ui.py`, registered in `tools/sweep.ps1` and
`tools/sweep-parts.json`) runs N seeds (default 5), each followed by the layout dump, a map view and a crash-log check,
and restores. Verify: a unit test of the drawing (same seed, same values; every value legal), then one `-Only
settings-random` run, its JSON and a frame or two read. Out of scope: pairwise coverage, a user-facing button.
