---
verified: 2027-01-01
source: observed (the `model:` and `effort:` lines of `.claude/agents/*.md`); the routing table of `.claude/agreement/model-routing.md` as it stood on 2026-12-04, for the reasons; how a subagent's effort resolves: code.claude.com/docs/en/sub-agents, code.claude.com/docs/en/model-config and code.claude.com/docs/en/env-vars, read 2027-01-01; vendor guidance by kind of work, read 2027-01-01: code.claude.com/docs/en/model-config, https://claude.dev/blog/getting-the-most-out-of-opus-5-6/ and https://platform.claude.com/docs/en/build-with-claude/effort; the version each alias gives (`opus` and `sonnet` give 5.6 from Claude Code v2.1.354): the same pages, read 2026-12-22; scores and costs per task by effort, read 2027-01-01: https://www.anthropic.com/news/claude-opus-5-6, https://www.anthropic.com/document/claude-opus-5-6-sonnet-5-6-system-card, https://cursor.com/cursorbench, https://artificialanalysis.ai/models/claude-opus-5-6, https://artificialanalysis.ai/models/claude-sonnet-5-6 and https://www.coderabbit.ai/blog/claude-opus-sonnet-5-6-code-review; prices: platform.claude.com/docs/en/models/overview, read 2026-12-22; Opus 5.6 against Fable 5.2, read 2027-01-01: https://artificialanalysis.ai/models/claude-opus-5-6, https://artificialanalysis.ai/models/claude-fable-5-2 and https://platform.claude.com/docs/en/models/overview
---

# Model routing: why each agent has its model and effort

The rule and the table of task, agent, model and effort are `.claude/agreement/model-routing.md`,
which loads every session. This entry keeps the reasons, read when a routing choice is in doubt or
a pin is to change (ADR 0030, item 12).

## Cost ratios

Fable costs twice Opus and four times Sonnet; Haiku is the cheapest by far.
In a docs-heavy phase the execution is most of the tokens, which is why a settled edit from a
complete brief goes to the `tester` (Sonnet, half of Opus's price) or `coder` (medium effort) and
not to the `architect`, even when it is to docs, skills or hooks.

## Why each agent has its model

| Task | Agent | Model | Why |
|---|---|---|---|
| Proposals, ADRs, answers to the critic, design docs, plans, design review | `architect` | Opus 5.6 | Judgment matters most here; of what was read, Opus wins on the composite index, hallucination, time and price (below). Not for executing a settled brief. |
| Adversarial second opinion on a proposal or major technical choice | `critic` | Opus 5.6 | Must be able to find what the architect missed; a weaker critic rubber-stamps. A language, UI toolkit or data storage choice is hard to reverse, so that launch names `model: fable` (below). |
| Implementation, debugging, non-trivial refactors, building debug interfaces | `coder` | Opus 5.6 | Best coding model at Opus price. Medium effort, high for the cases the rule names (below). |
| Writing tests, fixing failing tests, small well-specified changes to code or docs | `tester` | Sonnet 5.6 | Fast and capable for scoped work at a quarter of Fable's cost. |
| Running test suites, lint, format, commits, mechanical file ops | `runner` | Haiku 5.5 | Cheapest by far; these tasks need reliability, not depth. |
| Independent review of a diff or unpushed commit; reports, does not fix | `reviewer` | Opus 5.6 | Must read code as well as the coder wrote it; a weaker reviewer rubber-stamps. |
| Pre-push sanity checks and the push itself | `pusher` | Sonnet 5.6 | Needs enough judgment to read test output and spot secrets, not enough to justify Opus. |

## Opus 5.6 against Fable 5.2, for the `architect` and `critic`

No benchmark read measures design or critique, so the choice is a judgment from neighbouring
tests. Figures read 2027-01-01 from Artificial Analysis (independent), Opus 5.6 first:

- Intelligence index at max, xhigh, high, medium and low: 65, 62, 61, 59, 59 against 62, 59, 58,
  54, 51.
- At high, per index task: 6.4 minutes against 19.0, and 44.8k output tokens against 122k.
- At high, AA-Omniscience non-hallucination: 65.29% against 42.02%.
- At high, Fable leads on GDPval-AA v2.1 (Elo 1719 against 1685), HLE-Diamond (73.8% against
  73.4%), CritPt v2 hard (73.0% against 70.5%) and AA-Omniscience accuracy (77.23% against
  74.93%).

The scores at high for single tests come from the data in the two model pages, which print the
scores at max.

Fable's list price is twice Opus's. The vendor's models overview says to "start with Claude Opus
5.6 for most workloads", and gives Fable "for demanding reasoning and long-horizon agentic work,
or when your evals on Claude Opus 5.6 at higher effort still fall short". Keeping Fable for the
critic on hard-to-reverse choices is also a judgment: a second model may see what the first
misses, which is untested.

## The effort pin

Every agent file pins its model (`model:`) and its effort (`effort:`) in frontmatter, so that the
level the owner picks for the session does not carry into a subagent. The levels are in the
rule's table. The reasons, on published 5.6 results (coding benchmarks and a composite index,
costs per attempted task):

- `coder` at medium: Opus medium costs 21 to 26% less per task than high and scores -2.4 to +0.3
  points against it. No `coder` run at medium had been measured outside those benchmarks when the
  pin was set, so its quality in this practice is unmeasured.
- A `coder` launch at high for hard debugging and for a safety boundary: no published comparison
  of the two levels on debugging was found, and a miss on a guard, privacy, sign-in or token code
  costs the most. The vendor's guidance on bug fixes is split: the Claude Code model page puts
  fixing a bug in an existing codebase at high, and its post on Opus 5.6 starts common features and
  bug fixes at medium. The rule follows the post for ordinary fixes.
- No middle coding tier: Opus low scores as medium does for 5 to 11% less, and Sonnet high is 4 to
  7 points below Opus low, so neither setting is a tier of its own worth an agent.
- `reviewer` stays at high: it is the one check on cheaper coding, and there is a single source
  for lowering it.
- `architect` and `critic` stay at high, above the vendor's suggested start of medium for Opus
  5.6: their work is where judgment matters most, and no benchmark read for this measures design or
  critique. A critic on Fable 5.2 runs at high too, that model's suggested start.
- `tester`, `runner` and `pusher` at medium: Claude Code's default for their models, so what they
  ran at under a session on another model. Sonnet high costs 63 to 92% more than medium for 2.6 to
  5.2 points on coding, and no evidence was found for another level on mechanical work.

An effort resolves in this order, the first that applies: `CLAUDE_CODE_EFFORT_LEVEL`; the Agent
call's `effort` (Claude Code v2.1.292 or later; it stays when the agent is resumed); the agent's
frontmatter; the level of the agent that spawned it, or one set for the current turn such as a
skill's `effort`; `CLAUDE_CODE_SUBAGENT_EFFORT` (v2.1.315 or later); the session's level, only on
the session's own model (on another model, that model's default). An agent with no file here
(`general-purpose`) has no pin: `CLAUDE_CODE_SUBAGENT_EFFORT` in the `env` block of the user's
settings covers it. A cap (`maxEffortLevel`, or an organization's) limits whatever the order
yields, and `CLAUDE_CODE_SUBAGENT_EFFORT` does not reach forks, forked skills or teammates.
