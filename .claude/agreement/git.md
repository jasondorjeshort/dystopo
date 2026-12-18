## Git

- Branch: the `Branch:` line of `CLAUDE.md`. Commit small and often, as work lands. Below HOLD commits are made from a
  brief (`commit` skill), by the `runner` unless the brief names another agent the policy lets
  commit; an agent whose brief has no commit leaves a clean, described working tree for the commit.
  A writer's own commit is the one the review reads, review fixes are amended into it, and no push
  is briefed while an unpushed commit is unreviewed.
  Wrap-up commits (`docs/HANDOFF.md`, WIP) are made by the main session at any usage level.
- Amend only to fold a review fix, a forgotten file or a message fix into the unpushed commit it
  belongs to. Never amend a pushed commit.
- The `pusher` pushes, launched fresh for each push with the user's request quoted in the brief
  (a resumed pusher's retry gets blocked; the `commit` skill says why); the main session may push
  when the user asked for the push in so many words. Never force-push. A push that is blocked
  anyway goes back to the user to run `git push` themselves; never route around the block.
- The `git-guard` hook denies destructive git for everyone, agents included, in Bash and
  PowerShell alike. Which agents may commit, integrate and push is policy in
  `.claude/hooks/policy.json`: the role keys setup writes for the level (`git.refusals`; the
  balanced row has any agent commit, only the `runner` integrate and only the `pusher` push; the
  main session is exempt); a project with its own branch or push model edits the policy file,
  never the hook. The denied list and each hook's fail mode: ADR 0006 and the hook specs.
- Every push is scanned commit by commit for personal data and runs on a plain line of its own (ADR 0018, ADR 0039).
- `privacy.allow`, `privacy.identities`, the never list, the user allow list and the identities
  file `~/.claude/privacy-identities.txt` are the owner's: edited from the main session, after
  asking the user; no brief, agent or hook grant edits them. A judged lift is written only by
  `privacy-scan.js --allow` from a verdict (`commit` skill, `judge.md`): `privacy.allow` or a `host`
  or `home` fingerprint, at broad also a `word` fingerprint and an `allow` record; never a field's.
  The fingerprints file and the verdicts are written by the CLI, the judge and the owner's rulings.
- Commit messages end with `Co-Authored-By: <model that did the work> <noreply@anthropic.com>`,
  for example `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`, and may carry a
  `Claude-Session:` trailer after it, the one place a session link is allowed (ADR 0020).
