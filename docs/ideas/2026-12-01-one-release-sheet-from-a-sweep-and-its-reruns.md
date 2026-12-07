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

Plan: one implementer (Opus-class). `tools/sweep.ps1` gets `-Combine <full> <rerun>...` (a mode like `-SummaryOnly`, no
parts run): it copies the full folder to a new one, overlays each rerun's frames for the parts that rerun covers,
records per part the commit its frames came from (`meta.json`, beside the existing `rerunOf`, T292), and writes
`summary.json` with each part taking its latest counted run; `tools/sweep-summary.py` does the part merge and
`tools/release-notes.py` reads the combined summary unchanged (so the hints stop naming the first run's red parts).
Out of scope: finding the previous folder (the related `-Prev` idea), the frames-miss-the-sheet check. Verify: a unit
test in `tools/test_sweep_summary.py` on synthetic folders (a red part green on rerun; a part in two reruns takes the
later), then `-Combine` over two real sweep folders in `out/` and the summary and sheet read back.
