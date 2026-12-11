---
date: 2026-12-11
kind: feature
related: [2026-10-13-s-pen-features.md]
---

# A tap with the pen's side button held drops a waypoint

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for on the S Pen idea; offered and accepted by the owner; not sanity-checked.

A stylus tap with the side button held (`MotionEvent.BUTTON_STYLUS_PRIMARY`, standard Android) drops a waypoint exactly at the tip, without the long-press menu; the waypoint action is the one the menu already offers (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/tracking/LongPressMenu.kt`). A plain pen tap stays a tap.
