---
date: 2026-12-02
kind: bug
related: [2026-11-21-the-horizon-view-moves-with-you.md]
---

# The Horizon view's first second shows old data

Source: the owner, after a small-plane flight of 2026-12-02 (cloudy the whole way, so no visual check of the views).

The owner: "When moving into horizon view the first second of display is weird. Some very old cached data? Easily triggered by moving away and back." Reproduce on an emulator (open, leave, move, return; frames each 100 ms) and find which cached state is drawn before the new read.
