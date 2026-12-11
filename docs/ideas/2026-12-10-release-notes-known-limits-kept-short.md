---
date: 2026-12-10
kind: chore
related: [2026-12-02-a-fast-releases-notes-catch-up-with-its-checks.md]
---

# The release notes' known limits kept short

Source: coordinator (claude-opus-5-5), a release; offered and accepted by the owner; not sanity-checked.

v0.1.56-alpha's notes carry 24 "Still from" lines under Known limits, back to 0.1.31, and each release adds one: `tools/release-notes.py` carries the previous notes' limits whole and the coordinator strikes only what it knows landed. A phone user reads a wall. The idea: the script keeps the last few releases' limits in full and moves older ones to one linked page (a file in the repository, or the oldest release that still lists them), or lists each older line for the coordinator to re-confirm or drop. Anchors: `tools/release-notes.py` (the known-limits block), the `release` skill's step 4.

Plan: one Sonnet-class chore, Python only, no build. In `tools/release-notes.py` (the carry-forward of known limits, near line 133) keep carrying a "Still from" line in the block only when its first release is within the last five releases; older ones are written under a separate "Older limits, re-confirm or drop" list after the end marker (in the draft only, never published), each with its original release, for the coordinator to move back or delete. Add the rule to the script's header docstring and the `release` skill's step 4 (one sentence). Verify: `python tools/run-tool-tests.py` (or `tools/test_release_notes.py` alone) with a new test: a previous notes file with limits from six releases carries five and lists the sixth below the markers; `python tools/release-notes.py` on the last tag's data shows the shorter block (the report quotes the counts). Out of scope: a linked page of old limits, rewording any limit, changing what the coordinator strikes.
