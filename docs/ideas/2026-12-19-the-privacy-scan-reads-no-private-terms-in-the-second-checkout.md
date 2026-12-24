---
date: 2026-12-19
kind: chore
related: []
---

# The privacy scan reads no private terms in the second checkout

Source: coordinator (claude-opus-5-5), an update; offered and accepted by the owner; not sanity-checked.

In the coordinator's second checkout `tools/PrivacyCheck.java scan` prints `"privateTerms": 0` and the note "0 private terms configured: no devtool.local.json", so every merge-body scan run there checks coordinates and public-area boxes only, not the names `devtool.local.json` lists (the CLAUDE.md privacy rule leans on it; `wave` skill, merge sequence step 2). Wanted: the scan finds the terms file another way on such a machine (a path setting naming the main checkout's file, read where present), or exits non-zero with a plain line when no terms file is found on a machine where one exists, so a coordinator never takes a terms-free pass for a clean one. Outranks the other tooling chores in the queue: it is the one gap in a privacy check the coordinator runs before every merge.

Plan: one Sonnet-class pass: one private file for this project in the home folder, read by every checkout (the owner,
2026-12-24: "I need two copies? Would this be better in ~?", and on the list all projects share, "I think it needs to be per
project"). The file is `~/.dystopo/devtool.local.json`, in the folder that already holds this project's emulator locks, in
today's format. (1) `tools/PrivacyCheck.java`, every mode (`staged`, `message`, `scan`): the names and boxes of the home file
and of a `devtool.local.json` in the checkout or its main checkout, added together, so neither hides the other. (2) `devtool`
and `tilebuild` (`Areas.kt` in each) read personal areas from the home file too; a checkout's own file wins on the same name.
(3) A file that is there but cannot be read fails every mode with one plain line naming the file, never what it holds.
(4) With no file at all the hooks pass and the scan exits 0 as today, but the scan prints one warning line on stderr that
private names were NOT checked, and `tools/verify-task.ps1`'s `privacy` step carries it into its result. (5) Docs: the
"Private terms" rows of `docs/reference/machines.md`, `CONTRIBUTING.md`, `docs/reference/code-layout.md`, the `wave` skill's
merge step. Verify: `python -I tools/test_privacy_check.py` and both `Areas` tests with a scratch home folder, never the real
one (home only, checkout only, both, unreadable, none); the three modes run once in a linked worktree. Out of scope: writing
the real file or removing a checkout's (the owner's), the base's push scan, `privacy.allow` and the never list.
