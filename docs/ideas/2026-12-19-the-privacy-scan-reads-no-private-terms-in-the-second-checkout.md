---
date: 2026-12-19
kind: chore
related: []
---

# The privacy scan reads no private terms in the second checkout

Source: coordinator (claude-opus-5-5), an update; offered and accepted by the owner; not sanity-checked.

In the coordinator's second checkout `tools/PrivacyCheck.java scan` prints `"privateTerms": 0` and the note "0 private terms configured: no devtool.local.json", so every merge-body scan run there checks coordinates and public-area boxes only, not the names `devtool.local.json` lists (the CLAUDE.md privacy rule leans on it; `wave` skill, merge sequence step 2). Wanted: the scan finds the terms file another way on such a machine (a path setting naming the main checkout's file, read where present), or exits non-zero with a plain line when no terms file is found on a machine where one exists, so a coordinator never takes a terms-free pass for a clean one. Outranks the other tooling chores in the queue: it is the one gap in a privacy check the coordinator runs before every merge.
