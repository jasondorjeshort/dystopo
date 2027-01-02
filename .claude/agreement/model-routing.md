## Model routing

Pick the subagent by what the task needs, not by what it touches; each one pins its own model and
effort in `.claude/agents/`. A settled edit from a complete brief is `tester` or `coder` work even
when it is to docs, skills or hooks; the `architect` is for the decision itself. Why each:
`docs/hatchery/reference/model-routing.md`.

| Task | Agent | Model | Effort |
|---|---|---|---|
| Proposals, ADRs, answers to the critic, design docs, plans, design review | `architect` | Opus 5.6 | high |
| Adversarial second opinion on a proposal or major technical choice (hard to reverse, so launched with `model: fable`: a language, UI toolkit or data storage choice) | `critic` | Opus 5.6 | high |
| Implementation, debugging, non-trivial refactors, debug interfaces | `coder` | Opus 5.6 | medium |
| Tests, failing tests, small well-specified changes to code or docs | `tester` | Sonnet 5.6 | medium |
| Test suites, lint, format, commits, mechanical file ops | `runner` | Haiku 5.5 | medium |
| Independent review of a diff or unpushed commit; reports, does not fix | `reviewer` | Opus 5.6 | high |
| Pre-push checks and the push | `pusher` | Sonnet 5.6 | medium |

A `coder` launch passes `effort: high` (the Agent call's parameter, which beats the pin) for hard
debugging (root cause unknown after a first look; a `coder` that reports it not found is followed by
a fresh launch at high, since a resume keeps the level) and for work on a safety boundary: a guard,
privacy, sign-in or token code. Otherwise no launch names an effort.
