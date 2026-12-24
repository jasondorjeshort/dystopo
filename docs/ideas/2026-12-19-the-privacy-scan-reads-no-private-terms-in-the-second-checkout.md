---
date: 2026-12-19
kind: chore
related: []
---

# The privacy scan reads no private terms in the second checkout

Source: coordinator (claude-opus-5-5), an update; offered and accepted by the owner; not sanity-checked.

In the coordinator's second checkout `tools/PrivacyCheck.java scan` prints `"privateTerms": 0` and the note "0 private terms configured: no devtool.local.json", so every merge-body scan run there checks coordinates and public-area boxes only, not the names `devtool.local.json` lists (the CLAUDE.md privacy rule leans on it; `wave` skill, merge sequence step 2). Wanted: the scan finds the terms file another way on such a machine (a path setting naming the main checkout's file, read where present), or exits non-zero with a plain line when no terms file is found on a machine where one exists, so a coordinator never takes a terms-free pass for a clean one. Outranks the other tooling chores in the queue: it is the one gap in a privacy check the coordinator runs before every merge.

Plan: one Sonnet-class pass on `tools/PrivacyCheck.java`, its test `tools/test_privacy_check.py` and
`docs/reference/machines.md`. (1) When neither the checkout nor its main checkout holds `devtool.local.json`, every mode
(`staged`, `message`, `scan`) looks for a path to it: the environment variable `DYSTOPO_PRIVATE_FILE`, else
`privateFile` in the gitignored `machine.local.json` at the checkout's or its main checkout's root (the file that
already holds the machine label, read as `tools/android-startup.py` reads it). (2) A path that is set but names no
readable file fails every mode with one plain line saying which setting is wrong and never what the file holds. (3) With
no file and no setting the hooks pass and the scan exits 0 as today, since some accounts have no such file, but the scan
also prints one warning line on stderr that private names were NOT checked, only coordinates and boxes, and
`tools/verify-task.ps1`'s `privacy` step carries that into its result, so nobody reads it as a clean pass. (4) The rows
"Private terms" of `docs/reference/machines.md` name the setting; the `wave` skill's merge step says what the warning
means. Verify: `python -I tools/test_privacy_check.py` with fixture files for each case (found by the variable, found by
`machine.local.json`, set but missing, none), and the three modes run once in a linked worktree. Out of scope: copying
the terms file between machines (the owner's to do), the base's push scan, `privacy.allow` and the never list.
