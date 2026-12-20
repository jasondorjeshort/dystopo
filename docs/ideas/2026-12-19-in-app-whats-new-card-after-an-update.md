---
date: 2026-12-19
kind: feature
related: [2026-11-08-two-channels-at-beta-alpha-untested-beta-swept.md, 2026-12-13-release-what-changed-drafted-from-merge-commits.md]
---

# An in-app "what's new" card after an update

Source: the owner, in chat; discussed with the coordinator (claude-opus-5-5), 2026-12-19.

After the app updates to a new version, show a card over the map once: up to three changes and up to two "please test" items, taken from the release notes and shipped in the APK (offline). It closes with one tap. A Settings row "Show what's new after updates" is on by default, and an About entry opens it again. Not shown on a fresh install. Anchors: the release notes' `what-changed` and `to-test` blocks (`tools/release-notes.py`, T549), the first-run flow in `androidApp/`. About half a day for one implementer, plus a debug route that shows the card.

Deferred because today the only tester is the owner, and T549 already gets them the test list: the `to-test` block at the top of the notes, the coordinator's push, and GitHub's release notification.

Waits: until the app has testers other than the owner (likely when the beta channel of the related idea exists); the owner, 2026-12-19: "this is overkill, unecessary, invasive though", then "half a day to implement doesnt SOUND like it's going to speed up development".
