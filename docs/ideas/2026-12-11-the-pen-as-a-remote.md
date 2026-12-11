---
date: 2026-12-11
kind: feature
related: [2026-10-13-s-pen-features.md, 2026-12-07-glove-mode-volume-keys-zoom.md]
---

# The pen as a remote while the phone is mounted

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for on the S Pen idea; offered and accepted by the owner; not sanity-checked. Moonshot.

With the phone on a bar or dash mount, the pen's button away from the screen gives the next instruction, recentres or marks a waypoint here. The vendor's remote-button API is proprietary (the S Pen idea's note on its licence); first establish whether the button reaches the app as a standard key event or a user-assignable shortcut, as the volume-key zoom does (`docs/ideas/2026-12-07-glove-mode-volume-keys-zoom.md`), before anything else.

Question: is a pen-button remote worth chasing when the first fact, whether the button reaches the app as a standard key event or a user-assignable shortcut, can only be learned on your real pen and phone (the emulator cannot show it) and the vendor's remote API is proprietary? Recommendation: rest it, with one cheap step for you when convenient: open any key-event logger or the app's debug key route (none exists today in `androidApp/src`, the volume-key idea is the nearest) while pressing the pen's button away from the screen, and tell me what arrives; a Plan follows only if a key event does.
Options: (a) rest, and you try the button once when convenient; (b) `Waits: at rest`; (c) not wanted, delete it.
Answer:
