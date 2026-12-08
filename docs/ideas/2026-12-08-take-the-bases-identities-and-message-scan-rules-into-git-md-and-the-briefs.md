---
date: 2026-12-08
kind: chore
---

# Take the base's `privacy.identities` and commit-message scan rules into `.claude/project/git.md` and the briefs

Source: coordinator (claude-opus-5-5), an update; offered and accepted by the owner; not sanity-checked.

The update dc4c638..da09e2a (Hatchery ADR 0036) left three things for this project:

- `.claude/agreement/git.md` now names `privacy.identities` among the owner's lists;
  `.claude/project/git.md`, which replaces it here, names none of them (the update skill's step 6,
  replaced sections).
- The base's `reviewer.md` (excluded here by `update.exclude`) blocks a change to `privacy.identities`
  until it is shown to be the owner's edit from the main session; this project's verifier template in
  the `brief` skill could carry the same check.
- The base's `commit` skill (excluded) writes the message to a file, scans it with
  `privacy-scan.js --message`, then runs `git commit -F`, and says a skill's name is not a request to
  push; the implementer and chore briefs could take the scan step.

One small task: update `.claude/project/git.md`, add the two checks to the `brief` skill's templates,
and note in ADR 0038 which of the excluded files' rules were taken.
