---
date: 2026-12-13
kind: feature
related: [2026-10-31-wrist-companion.md]
---

# A home-screen widget and a quick-settings tile for recording and the elevation

Source: coordinator (claude-fable-5-2), the owner asked; offered and accepted by the owner; not sanity-checked.

Starting or stopping a recording, and reading the elevation, both need the app open. The recording's state is
already one object (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/tracking/RecordingStatus.kt`)
and the app has no widget and no quick-settings tile.

The idea: a quick-settings tile that starts and stops a recording, and a small home-screen widget with the elevation,
the recording's time and distance, and the same button. Differs from the wrist companion: the same glance with no
second device. Lever: a recording started from the lock screen at the trailhead is one that is not forgotten.

## Open
- What the widget may show with the app not running (a last fix and its age, never a stale figure shown as live).
- The battery cost of a widget that updates; the battery doctrine idea applies.
- Agent-testable: a debug route that reports what the tile and the widget drew.

Plan: one pass (Opus-class), the quick-settings tile only; the widget stays for a later pass once the battery doctrine
idea has a measure for a widget's updates. (1) A `android.service.quicksettings.TileService` subclass in a new
`app/tracking/RecordingTile.kt` (the app's own class named `TileService` is a different thing: import by full name),
declared in the manifest with its icon and label "Record track"; its state follows `RecState`
(`app/tracking/RecordingStatus.kt`): active while recording or paused, subtitle the state's word. (2) A tap while idle
starts a recording in the last-used mode through `Tracking.start`; while recording, stops it through `Tracking.stop`.
If the platform refuses a location foreground service started from the tile with the app in the background, the tap
opens the app on the recording controls (`startActivityAndCollapse`) instead, and the report says which path each API
level took. (3) A debug route `GET /tracks/tile` (the tile's last drawn state, label, subtitle) and `POST
/tracks/tile/click`. Verify: the emulator with the tile added (`cmd statusbar add-tile`), a click from idle and from
recording, the shade's frame viewed, `GET /tracks` state agreeing; strings in the report (ADR 0031);
`docs/reference/android-debug-routes.md`. Out of scope: the widget (the pass cuts the file to it and leaves it without
a block), the elevation on the tile.
