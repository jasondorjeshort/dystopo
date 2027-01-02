---
date: 2027-01-01
kind: chore
---

# An implementer says when the root cause was not found

Source: coordinator (claude-opus-5-6), an update; offered and accepted by the owner; not sanity-checked.

Since 3ee82d8bc the base's coder opens its report with `Root cause: not found` when it has not established the cause of
a bug. This project takes none of the base's agent files (ADR 0038), and `.claude/skills/brief/implementer.md` has no such line,
so a patch of the symptom can be reported, verified and merged as a fix.

The idea: the Report paragraph of `.claude/skills/brief/implementer.md` asks for it on a bug task: the first line says
`Root cause: <one sentence>` or `Root cause: not found`, with what was ruled out. On `not found` the coordinator launches a
fresh Opus-class agent with `effort: high` (the `wave` skill, Model per kind of work) and does not merge the patch as a fix.

Lever: it outranks `docs/ideas/2026-11-22-research-agents-must-fetch-their-sources.md` among the ideas on agent reports, since
a false fix reaches the release.
