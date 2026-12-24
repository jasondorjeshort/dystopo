---
date: 2026-10-31
kind: feature
related: [2026-10-13-spoken-directions-and-detail-levels.md]
---

# Ask the map a question by voice, hands in the straps

Everything a hiker wants mid-stride is now a number the app has: how far to water, when to turn back, how high am I,
how far to the top, what is that peak, is the pressure falling. Let the user ask with the phone in the pocket: a wake
word is out, but a headset button or a long press on the position button can start Android's own speech recogniser,
which works offline on recent phones with no dependency, and the app already speaks through NavSpeech. A fixed grammar
of a dozen questions answered by the readout, the clock, the water list and the viewshed; anything else gets "I can
answer distance, time, height, water, turn-back and peaks". No audio leaves the phone. Open: the recogniser's offline
model availability per phone (a Settings row that says whether it is there), the microphone permission (a new
permission, so the owner's word first), the trigger with the screen off.

Recorded 2026-10-31 at the close of wave 23 from the coordinator's list, moonshots included at the owner's invitation.

Plan: one Opus-class pass (the owner, 2026-11-11: as recommended; 2026-12-23, for mitts: "a hands-free alternative would be
incredible"), fourth of the mitts controls, after the three views and the spoken press. (1) A setting, off by default; push to
talk only, no wake word, nothing listening in the background. With it on, a held volume down speaks where you are, then a tone
and one short listen; a headset's button listens at once, navigating or recording with the map in front, unless music plays
(`isMusicActive`). Not the position button: its long press locks the orientation (`Recenter.longPress`). (2) `RECORD_AUDIO`
asked at first use; audio never sent online: `EXTRA_PREFER_OFFLINE` "may have no effect" (Android's documentation), so
`createOnDeviceSpeechRecognizer` (Android 12 on) where `isOnDeviceRecognitionAvailable`, else the Settings row says why and it
stays off. (3) `shared`: a pure grammar.
Questions ("tell me my elevation", distance, time, water, turn-back) answered by the readout, `TurnClock.spoken` and
`WaterText.spoken`; commands: zoom in, zoom out, north, south, east, west (a quarter of the screen), "where am I", "what's
next", "show the whole route" (the three views); anything else gets what it can answer. (4) Verify: grammar tests; a debug
route that feeds a text; the report asks for a phone test in wind. Out of scope: the phone in the pocket or the screen off
(it needs a microphone service begun on screen), peaks.
