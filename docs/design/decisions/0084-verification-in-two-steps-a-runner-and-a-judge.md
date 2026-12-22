# 0084. Verification in two steps: a runner that waits once, a judge that reads

Date: 2026-12-11
Status: accepted (the coordinator's, on the owner's leave of 2026-12-09 and choice of 2026-12-10); what the runner runs, and Decision 8, amended by ADR 0088

Record: the owner, 2026-12-09: "You may make any verification simplifications you'd like to try for the rest of this
wave. In general we have not had a lot of bugs and our verification is probably a bit of overkill."; the owner's choice
of 2026-12-10 ("Verifier split + T470", wave 57's paragraph in `docs/TASKS.md`); the read-only research of 2026-12-10
on cheaper verification (its conclusions carried into task T474); the wave 57 critic's objections 7, 10 and 16. Amends
ADR 0043's verifier role; ADR 0048's crossing scenario is read under it (Decision 5).

## Context

Wave 56's verifiers took most of their tasks' fresh tokens: T472's 2.1M of 3.0M, T443d's 2.5M of 3.8M
(`tools/agent-cost.py`, `docs/reference/agent-cost.md`). The work they did was small; the waiting was not. A
subagent's prompt cache lasts 5 minutes, also on a subscription (Claude Code docs, prompt caching, "Cache lifetime"
and "Subagents and the cache"), and every request after a gap longer than that writes the whole context again. T472's
verifier woke about 20 times over 4.4 h, about 13 minutes apart, each time with a 65k to 75k context read in: about
2.05M written against 13M read. It had read the report, the diff and the docs before the run started, so every wake
carried them. (That a background wait's wake rewrites the cache is not stated by the docs; it follows from the rule
and from T472's record.)

What verifiers caught, waves 54 to 56 (the merge entries and the wave records): 8 real defects in about 24 verified
tasks; 7 showed in a part's red, the a11y output, a summary or the diff (three a11y baselines, a step expectation,
`two-maps` red, two registry values, one false positive); one needed a live look (T434's leak of a removed area's row).
The eye is needed for the scenario checks a Done when asks for, not for a part's failure.

`tools/verify-task.ps1` (T246, T296, T401) already ran the mechanical half; the agent waited on it and then judged.

## Decision

1. **Two steps.** A task branch is verified by a **runner** (Haiku-class) and then a **judge** (Sonnet-class, a fresh
   agent); templates in `.claude/skills/brief/verifier.md`, launch order in the `wave` skill, Verify.
2. **The runner waits once.** Its brief carries machine facts only and the paths of the files the coordinator wrote
   (the report as text, the Checks file, a scenario script). Its first tool call starts `tools/verify-task.ps1` with
   `run_in_background`; it waits once, on the exit notice, with no polling, no sleep and no command between; it never
   fixes; it reruns only for `main` moved (`-AllowBehind`) or the machine's reasons, once; it reports the RESULT line
   and the path of `judge-input.md`. The context its wake carries stays small, so a long run costs a few small
   writes instead of twenty large ones.
3. **The script writes the judge's input.** `verify-task.ps1` gains a last step, `judge-input`, that writes
   `<Out>\judge-input.md` after every run, red or green: RESULT, the summary verbatim, each step's verdict and
   figures, the first red step's error and log tails, the sweep's parts (with `kind`, `known` and `flaked` copied as
   they are when a part carries them: the fields T481 adds), the scenario's output, every PNG and JSON path;
   `-Only judge-input` writes it again from a recorded folder. It gains `-Scenario <file>` (a `.py` or `.ps1` the
   brief names, run after the checks and before the stop, so on the run's emulator when it booted, its output
   captured). No existing step changes (`docs/reference/verifying-a-task.md`).
4. **The judge reads.** It reads `judge-input.md`, views every PNG it lists, reads the diff, the report and the Done
   when, judges the Interacts-with crossing and privacy, and returns MERGE, MERGE WITH NOTES or FIX. It runs nothing
   that builds, boots or waits, so it has no wakes. An item that needs a live look nothing recorded goes back to the
   coordinator.
5. **Live scenarios.** A judge never looks at a kept emulator: `.claude/hooks/emulator-stop.js` stops the emulators an
   agent booted when that agent ends, so the runner's is gone before the judge starts (the critic's objection 7). A
   scenario the Done when asks for is therefore recorded by the run: a step of the task's own `features` part, or a
   `-Scenario` script. ADR 0048's crossing between two tasks of a wave is such a step of the task that merges second,
   which the judge reads.
6. **The single verifier stays as the fallback**, for a task whose Done when needs a live scenario no script records;
   the coordinator names it in the wave paragraph or the brief. A task whose Done when is wholly in its Checks block
   keeps its one Haiku-class verifier (T296), under the same one-wait rule.
7. **A FIX round** is a runner rerun on the new head plus a small judge (the FIX, the delta's diff, the new file).
8. **Target and reversal.** Under 0.5M fresh tokens per task's verification, read with `tools/agent-cost.py` on T475
   and T476 (the first tasks verified this way; T473 takes the fallback) against T472's and T443d's verifiers; the
   coordinator writes the figure into the `wave` skill's whole-cost line. If a judge misses a defect the single
   verifier would have found (a later sweep, a fix round or the owner shows it, and the run had recorded what showed
   it or the fallback should have been named), verification goes back to the single verifier for every task until
   this record is amended.

Rejected:
- Raising the subagent cache to an hour (`CLAUDE_CODE_SUBAGENT_PROMPT_CACHE_TTL=1h`). It cuts the price of each wake
  but keeps the wakes, and doubles the write price for every other subagent, implementers included, which work
  without gaps. Kept on one PC as a stopgap until this lands, then removed.
- A judge that boots its own emulator to re-run scenarios: it pays the boot and the waits this record removes; the
  fallback covers the rare task that needs it.
- A Haiku-class agent judging alone: the eye on PNGs and the diff review is where a cheaper model misses.

## Consequences

- Per emulator task an estimated 0.25M to 0.35M fresh tokens for the two agents against 2.1M to 2.5M; wave 56 had
  five such verifiers, about 10M fresh tokens a wave (research estimate, to be measured, Decision 8).
- Two hand-offs: what the runner does not record, the judge cannot see. The file carries every figure, path and the
  first red step verbatim for that reason, and a task with an unrecorded live check takes the fallback.
- A Done when that needs a live scenario has to be written as a step or a script, or name the fallback, at planning.
- The judge removes the verify worktree after reading (the sweep's PNGs live in it); the runner leaves it.
- Carry-back: the base has neither this project's verifier templates nor its verify script, so the split itself is not
  carried back; the one-wait rule (a subagent waiting on a long command starts it first and waits once) goes to the
  base as an idea titled `For the base: ` once T475 and T476 have measured it (ADR 0038's `brief` row).
- Changed with this record: `.claude/skills/brief/verifier.md`, `SKILL.md` and `implementer.md`, the `wave` skill
  (Roles, model per kind of work, Verify, the whole-cost line), `.claude/project/one-review.md` and
  `model-routing.md`, `tools/verify-task.ps1` and its test, `docs/reference/verifying-a-task.md`, ADR 0038's `brief` row.

- Prediction, check when T476 merges: the runner and the judge of T475 and of T476 each take under 0.5M fresh tokens
  together, and neither judge's verdict is overturned by the closing sweep of wave 57.
