---
date: 2026-12-11
kind: feature
related: [2026-10-13-s-pen-features.md]
---

# Handwriting a place name into the search box with the pen

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for on the S Pen idea; offered and accepted by the owner; not sanity-checked.

Writing on the search box with a stylus enters text, through Android 14's built-in stylus handwriting for text fields (no vendor SDK); check whether the Compose text field the search box uses (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/search/SearchOverlay.kt`) has it on already or needs it enabled. Small.

Plan: one small pass, an Opus-class implementer, the phone only. `SearchOverlay.kt` line 289 uses Compose `BasicTextField`, which takes the system's stylus handwriting on Android 14 and later when nothing blocks it. First find out on an API 34+ emulator whether writing with an injected stylus (`adb shell input stylus swipe`, tool type stylus) already enters text; if it does, the change is a test plus a line in `docs/reference/android-app.md` and nothing else. If not, enable it on that field (the platform's handwriting opt-in on the view or the Compose modifier, no vendor SDK, no new dependency) and keep the field's focus and IME behaviour unchanged. Verify: `./gradlew check`; emulator screenshots of a stylus-written query reaching a result (public place, e.g. Rainier). Out of scope: handwriting elsewhere (trip names, waypoint names), and a real-pen check, which the owner does and reports.
