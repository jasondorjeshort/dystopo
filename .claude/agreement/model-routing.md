## Model routing

Pick the subagent by what the task needs, not by what it touches; each one pins its own model in
`.claude/agents/`. A settled edit from a complete brief is `tester` or `coder` work even when it is
to docs, skills or hooks; the `architect` is for the decision itself. Fable costs two and a half
times Opus and five times Sonnet. Why each model: `docs/hatchery/reference/model-routing.md`.

| Task | Agent | Model |
|---|---|---|
| Proposals, ADRs, answers to the critic, design docs, plans, design review | `architect` | Fable 5.1 |
| Adversarial second opinion on a proposal or major technical choice (a process proposal may take Opus by override; a language, toolkit or storage choice gets Fable) | `critic` | Fable 5.1 |
| Implementation, debugging, non-trivial refactors, debug interfaces | `coder` | Opus 5.5 |
| Tests, failing tests, small well-specified changes to code or docs | `tester` | Sonnet 5.5 |
| Test suites, lint, format, commits, mechanical file ops | `runner` | Haiku 5.5 |
| Independent review of a diff or unpushed commit; reports, does not fix | `reviewer` | Opus 5.5 |
| Pre-push checks and the push | `pusher` | Sonnet 5.5 |
