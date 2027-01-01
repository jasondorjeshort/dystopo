Replaces `.claude/agreement/git.md` for this project: `CLAUDE.md` › Working in parallel and Rules
(each implementer commits and pushes its own `task/*` branch and reports; no pull requests, ADR 0043:
the coordinator merges a verified branch, and its own doc edits go straight to `main`; `git-guard`
enforces `.claude/hooks/policy.json`; never `--no-verify`; a subagent may pull, merge or rebase `main`
but not commit there, ADR 0036; pushes of `main` are verified from the remote). This grants the coordinator the push of its own doc
edits, a triage's included, without asking, unless `origin/hold/main` stands (`wave` skill, A hold on
main); where a base skill names a `runner`, a `pusher` or a `commit` skill for a commit on `main`, the
coordinator does it here. As in the base:
every push is scanned for personal data, and `privacy.allow`, `privacy.identities`, the never list
and the user allow list are the owner's, edited from the main session after asking the owner; no
brief, agent or hook grant edits them (Hatchery's ADR 0018 and ADR 0036; the `brief` skill).
Decided in ADR 0020, ADR 0035, ADR 0036 and ADR 0043.
