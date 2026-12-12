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

Plan: one Opus-class pass (the owner, 2026-11-11: as recommended): push to talk only (a long press on the position button or a headset media button while navigating or recording; no wake word, nothing listening in the background), `RECORD_AUDIO` asked at first use, Android's `SpeechRecognizer` with `EXTRA_PREFER_OFFLINE`; where the offline model is missing the Settings row says so and the feature stays off (audio never sent online). Answers from what is computed: the readout, `TurnClock.spoken`, `WaterText.spoken`. A debug route feeds a text question.
