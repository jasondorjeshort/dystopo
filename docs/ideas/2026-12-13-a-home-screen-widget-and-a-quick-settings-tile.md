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
