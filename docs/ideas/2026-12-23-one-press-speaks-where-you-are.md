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

Use: 2026-12-24, coordinator (claude-opus-5-6): the same line spoken by touch, for bare hands: a speak action in the large readout view (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/readout/GlanceText.kt`), since a tap on the readout bar already opens that view (`ReadoutStrip.kt`).

Plan: one Opus-class pass, third of the mitts controls: after the three views (which split short from held presses) and
wave 62's elevation call-outs (which let the voice run without navigation). (1) The press: a held volume down with the map in
front, nothing else; a press begun while the app speaks stays the system's volume. (2) `shared`, `readout/`: a pure rule for
the words, in the user's units: the readout's elevation; the distance left to the end (navigating) or back (a recording's way
back); `TurnClock.spoken` where that clock runs. Without a current fix it says so and since when, never an old figure as now.
(3) `NavSpeech.kt`: a line asked for, so spoken with Spoken directions off or muted too; a turn direction due goes first; no
voice installed: a notice on the map. (4) Verify: unit tests (navigating, recording, neither, no fix, no clock, both units);
a debug route that asks and returns the line, listed in `GET /nav/speech`; an emulator long press with the silent engine, the
volume unchanged; strings in the report. Out of scope: a press with the phone put away, the headset's button (the voice idea
has it), speech at a set time (the call-outs speak without a press).
