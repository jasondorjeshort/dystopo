---
date: 2026-12-09
kind: chore
---

# For the base: the update's step 9 gives the command that builds the cap-check file list

Source: the update 2026-12-09's chore (claude-sonnet-5-5), offered by the coordinator (claude-opus-5-5) after an update; offered and accepted by the owner; not sanity-checked by the base.

`update-from-hatchery` step 9 says to run `--cap-check` "over the docs", but `policy.js --cap-check` takes a list
file and the skill gives no command that builds the list. The chore had to work one out:
`git ls-files 'docs/*.md' '.claude/*.md' CLAUDE.md > <scratch>/list.txt`, which gave 635 files.

Proposal: step 9 gives that one line, or `policy.js --cap-check` defaults to the tracked Markdown when no list is
given, so every project runs the same set.
