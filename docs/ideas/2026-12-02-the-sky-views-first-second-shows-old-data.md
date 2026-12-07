---
date: 2026-12-02
kind: bug
related: [2026-11-21-the-horizon-view-moves-with-you.md]
---

# The Horizon view's first second shows old data

Source: the owner, after a small-plane flight of 2026-12-02 (cloudy the whole way, so no visual check of the views).

The owner: "When moving into horizon view the first second of display is weird. Some very old cached data? Easily triggered by moving away and back." Reproduce on an emulator (open, leave, move, return; frames each 100 ms) and find which cached state is drawn before the new read.

Plan: one implementer (Opus-class), debug-first. Reproduce on an emulator (the Rainier pack): open the Horizon view at one fix, leave it, move the fix (`POST /location`) beyond `LookDown.moveThresholdM`, return by the switch, and grab frames every 100 ms with the existing `drawn.firstFrames` (T424: `ms`, `down`, `land`, `pending`, `sky`) plus a screenshot loop; do it looking up, looking down (`altM`) and in the Panorama. Suspects, from the code: the stand-in rule in `docs/reference/android-horizon-view.md` (The cache: while the next horizon is swept, the last one from the air stands in, and `Gnss.HORIZON_KEEP` keeps three, so a horizon for the old position is drawn for the first second), the Horizon view's chosen-point and fix holds (`SkyViewHolds`), and Compose state remembered across the leave and return (`HorizonScreen.kt`, `HorizonUi.markOpened`). Fix the cause found: a stand-in horizon drawn only when it is for the same place (within the move threshold), otherwise the pending state T424 already draws for looking down (`landPending`) and an equivalent for looking up; the report names which cached state it was. Files: `app/horizon/HorizonScreen.kt` (last in the series after T468, T469, T470), `app/gnss/Gnss.kt` (the stand-in), tests in `androidApp/src/test` for the stand-in rule, an extension of the `horizon-down` step's first-frames check to the up case in `tools/android-ui.py` (an end block), the doc line. Verify: the frames viewed, `check`. If the cause is the deliberate stand-in (T408's no-blank rule), stop and report with the two shapes; that choice is the owner's.
