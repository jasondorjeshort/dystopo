---
date: 2026-12-23
kind: feature
related: [2026-10-30-pace-and-climb-zones-with-a-tone.md, 2026-12-23-one-press-speaks-where-you-are.md, 2026-11-14-the-route-ahead-spoken.md]
---

# Elevation call-outs: the app says when you pass each 1,000 feet

Source: the owner, 2026-12-23, talking about using the phone in mitts: "simply telling you when you pass each 1000 feet (or whatever interval is set) in elevation"; and "elevation call-outs is an easy next-wave fit I think".

"Passing 8,000 feet", said once as each interval is crossed, climbing or going down, with the phone in the pocket. No
button, no microphone, no new permission. Differs from the altitude line on the pace and climb zones idea, which sounds
at one height the user sets.

Anchor: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/nav/NavSpeech.kt` speaks only turn
directions and its engine lives only while navigating; a recording without a route would need the voice too
(`androidApp/.../app/tracking/TrackingService.kt`).

Plan: one Opus-class pass, for wave 62 (the owner's words above). (1) `shared`, in `readout/`: a pure rule over the
elevation the readout shows (not raw GPS), giving a line when a multiple of the interval is crossed; said again only
after moving clearly away from that height (a margin measured on replays), so hovering on 8,000 ft repeats nothing; the
first fix says nothing, a jump over several lines says the last one only. Unit tests: up, down, hover, noise, jump, a
gap in the fixes. (2) App: a setting, off by default, with the interval in the user's units (feet: 500, 1,000, 2,000;
metres: 100, 250, 500; 1,000 ft and 250 m to start with), working while recording or navigating, screen off included;
the engine shared with `NavSpeech`, a turn direction going first. (3) A debug route that lists what was said, driven by
a replay. Round elevations, not feet climbed since the start: the coordinator's recommendation of 2026-12-23, which the
owner has not answered; name it in the report. Strings shown in the report (ADR 0031). Out of scope: the microphone, a
spoken line on a button.
