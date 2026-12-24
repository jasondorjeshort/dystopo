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

Plan: one Opus-class pass, first of the mitts controls after wave 62's key pass (the owner, 2026-12-24, of three choices: "Map
screen only"). (1) A setting, off by default, with one line offering it when a recording starts. While it is on and a recording
or a navigation runs, MainActivity shows over the lock screen (`setShowWhenLocked`, Android 8.1 on; on 8.0, the oldest phone the
app takes, the setting says it cannot); it ends when both have ended. (2) One pure rule in `shared` says what is open while locked:
the map with the position, the route or the track being recorded, the navigation card, the readout, zoom, recentre and the
volume keys. All else asks for the unlock first (`requestDismissKeyguard`) and goes on after it: search, Tracks and routes, Share,
Settings, finishing or deleting a recording, and any link into the app. Saved tracks are not drawn while locked, and a screen
that was open when the phone locked gives way to the map. Which of these the app has is listed from the code, each with its
case; a control not listed asks for the unlock. The recording notification's own Finish button (`TrackNotification.kt`), which
saves and ends the recording on the lock screen today, asks for the unlock too, whatever the setting (the owner, 2026-12-24,
recorded from an offer; `setAuthenticationRequired`, Android 12 on, and below it the button opens the app, which asks); its
Pause and Resume stay as they are. (3) `GET /debug/lock` reads locked, shown and why; nothing it returns is new.
(4) Verify: unit tests of the rule; an emulator with a PIN: recording and not, the setting on and off, a wake by the power key,
the volume keys over the lock (unconfirmed, check first), each gated control, the notification's Finish, frames of all; strings in the
report. Phone test for the owner: the power button in mitts. Out of scope: waking the screen by itself, the app's own Pause and
Resume without the unlock.
