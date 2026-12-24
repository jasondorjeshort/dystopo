---
date: 2026-12-23
kind: feature
related: [2026-12-07-glove-mode-volume-keys-zoom.md, 2026-12-23-a-held-volume-key-steps-through-three-views.md]
---

# The map over the lock screen while recording or navigating

Source: coordinator (claude-opus-5-6), the owner asked how the phone could be used in mitts; offered and accepted by the owner; not sanity-checked.

In mitts nobody can swipe or type a PIN, and goggles may defeat face unlock, so a phone taken out of the pocket shows
no map at all. While a recording or a navigation runs, the power button alone would bring the map up over the lock
screen. Every other control in mitts depends on this one. A setting, since anyone holding the phone would see the map
and the position.

Anchor: `androidApp/src/main/AndroidManifest.xml` and MainActivity; nothing in `androidApp/src/main` asks to show when
locked today (`setShowWhenLocked`).

The owner, 2026-12-23, after trying the mitts: "The volume keys work. Mitts won't fit in my pocket at all but I can get the
phone out." So the phone in the hand is the way it is used in mitts, and this idea goes first of the winter controls
(the coordinator's recommendation).
The power button can be pressed in the mitts too (the owner, 2026-12-23), so the wake this idea needs works.

## Open
- What stays behind the lock: saved tracks, sharing, settings, removal.
- Off by default, or offered when a recording starts.
