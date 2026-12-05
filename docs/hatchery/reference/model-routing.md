---
verified: 2026-12-04
source: observed (the `model:` and `effort:` lines of `.claude/agents/*.md`); the routing table of `.claude/agreement/model-routing.md` as it stood on 2026-12-04
---

# Model routing: why each agent has its model

The rule and the table of task, agent and model are `.claude/agreement/model-routing.md`, which
loads every session. This entry keeps the reasons, read when a routing choice is in doubt or a
pin is to change (ADR 0030, item 12).

## Cost ratios

Fable costs two and a half times Opus and five times Sonnet; Haiku is the cheapest by far.
In a docs-heavy phase the execution is most of the tokens, which is why a settled edit from a
complete brief goes to the `tester` or `coder` and not to the `architect`, even when it is to docs,
skills or hooks.

## Why each agent has its model

| Task | Agent | Model | Why |
|---|---|---|---|
| Proposals, ADRs, answers to the critic, design docs, plans, design review | `architect` | Fable 5.1 | Strongest reasoning; worth the cost where judgment matters most. Not for executing a settled brief. |
| Adversarial second opinion on a proposal or major technical choice | `critic` | Fable 5.1 | Must be able to find what the architect missed; a weaker critic rubber-stamps. A process proposal may take an Opus critic by model override; a language, toolkit or storage choice gets Fable. |
| Implementation, debugging, non-trivial refactors, building debug interfaces | `coder` | Opus 5.5 | Best coding model at Opus price. Effort pinned to high because its default is medium. |
| Writing tests, fixing failing tests, small well-specified changes to code or docs | `tester` | Sonnet 5.5 | Fast and capable for scoped work at a fifth of Fable's cost. |
| Running test suites, lint, format, commits, mechanical file ops | `runner` | Haiku 5.5 | Cheapest by far; these tasks need reliability, not depth. |
| Independent review of a diff or unpushed commit; reports, does not fix | `reviewer` | Opus 5.5 | Must read code as well as the coder wrote it; a weaker reviewer rubber-stamps. |
| Pre-push sanity checks and the push itself | `pusher` | Sonnet 5.5 | Needs enough judgment to read test output and spot secrets, not enough to justify Opus. |

## The effort pin

Each agent file pins its model in frontmatter (`model:`), and some pin `effort:` too. The
`architect`, `critic`, `coder` and `reviewer` carry `effort: high`; Opus's default effort is
medium, so without the pin the `coder` and `reviewer` would run below what their rows assume. The
`tester`, `runner` and `pusher` carry no effort line and run at their model's default.
