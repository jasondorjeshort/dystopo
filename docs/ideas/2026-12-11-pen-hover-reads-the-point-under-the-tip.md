---
date: 2026-12-11
kind: feature
related: [2026-10-13-s-pen-features.md, 2026-12-07-tap-a-point-to-read-its-slope.md]
---

# The pen's hover reads the point under its tip

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for on the S Pen idea; offered and accepted by the owner; not sanity-checked.

While a stylus hovers over the map (the standard Android hover events, no vendor SDK), a small tag under the tip shows the point's elevation, its slope (the slope idea's window and units) and the nearest feature's name, with no tap; it is what the long-press menu reads (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/tracking/LongPressMenu.kt`), lighter and live. The emulator can inject hover; a real pen cannot be checked from here.
