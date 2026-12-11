---
date: 2026-12-11
kind: feature
related: [2026-10-13-s-pen-features.md]
---

# A tap with the pen's side button held drops a waypoint

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for on the S Pen idea; offered and accepted by the owner; not sanity-checked.

A stylus tap with the side button held (`MotionEvent.BUTTON_STYLUS_PRIMARY`, standard Android) drops a waypoint exactly at the tip, without the long-press menu; the waypoint action is the one the menu already offers (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/tracking/LongPressMenu.kt`). A plain pen tap stays a tap.

Plan: one Opus-class implementer, the phone only. In the map's touch handling that feeds `LongPressMenu.kt` (the "Waypoint here" action is its own function there), treat a stylus tap (tool type `TOOL_TYPE_STYLUS`) with `BUTTON_STYLUS_PRIMARY` held as that same action at the tip, with a short haptic and the waypoint sheet as the long-press path opens it; a plain pen tap and every finger gesture are unchanged, and a button-held drag does not drop one. Pure part: the decision (tool type, buttons, tap versus drag) as a function with a unit test beside the other touch tests. Debug: `POST /...` route named by the implementer beside the map routes that replays a stylus event with the button state and reports the waypoint made as JSON. Verify: `./gradlew check`; an emulator stylus tap injected over adb with and without the button; screenshots, public area only. Document in `docs/reference/android-app.md`. Out of scope: hover, the eraser end, other buttons.
