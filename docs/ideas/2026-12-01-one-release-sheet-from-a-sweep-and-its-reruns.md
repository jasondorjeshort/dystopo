---
date: 2026-12-01
kind: chore
related: [2026-11-24-the-closing-sweep-finds-its-own-prev.md, 2026-11-26-check-first-says-when-frames-miss-the-sheet.md]
---

# One release sheet from a sweep and its reruns

Source: coordinator (claude-opus-5-5), the owner's brainstorm request after a release (v0.1.49-alpha, wave 52); offered and accepted by the owner; not sanity-checked.

v0.1.49-alpha's before-and-after sheet came from a folder an agent built by hand: the full closing sweep, with the
`a11y` and `features-sky` frames of a counted rerun on a later commit copied over it, then `sweep.ps1 -SummaryOnly
-Prev`. Its `summary.json` still read the first run's red parts, and the release notes' hints named them. A
`sweep.ps1 -Combine <full> <rerun>...` would build that folder, record which commit each part's frames came from, and
write a summary whose parts take their latest counted run. Anchor: `tools/sweep.ps1`, `tools/release-notes.py`.
Outranks "The closing sweep finds its own -Prev", which finds the previous folder but not this one's reruns.
