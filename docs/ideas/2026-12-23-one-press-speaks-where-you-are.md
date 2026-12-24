---
date: 2026-12-23
kind: feature
related: [2026-10-31-ask-the-map-by-voice.md, 2026-12-23-elevation-call-outs.md, 2026-12-07-glove-mode-volume-keys-zoom.md]
---

# One press speaks where you are: elevation, distance left, turn-back time

Source: coordinator (claude-opus-5-6), the owner asked how the phone could be used in mitts; offered and accepted by the owner; not sanity-checked.

A press that works in mitts, and the app reads out the elevation, the distance left and the turn-back time. The owner,
2026-12-23: "Something like 'tell me my elevation' would be useful on their own though." Needs no microphone, unlike
asking by voice, and gives that idea its trigger and its answers. It could also speak by itself at a set time.

Anchor: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/nav/NavSpeech.kt` (the voice),
`TurnClock.spoken` and the readout (the words).

## Open
- The press: a headset's button, a small Bluetooth button on the pack strap, a volume key, or slapping the phone twice
  through the pocket (steps and falls could set it off). Whether a volume key reaches the app with the screen off is
  not confirmed; try it on a phone first.
- With the map in front the press is a held volume down (agreed 2026-12-23), and the volume
  keys work in the owner's mitts (tried 2026-12-23). "Mitts won't fit in my pocket at all but I can get the phone out", so
  no key is pressed in the pocket: with the phone put away only a button outside it, a slap from outside, or speech at a
  set time or height can serve.
- A headset button also controls music: who gets the press.
