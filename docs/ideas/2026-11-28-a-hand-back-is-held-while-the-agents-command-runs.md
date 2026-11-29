---
date: 2026-11-28
kind: chore
related: [2026-11-17-a-cost-budget-in-every-brief-from-past-tasks.md]
---

# A subagent's hand-back is held while a command it started still runs

Source: coordinator (claude-fable-5-2), a wave close; offered and accepted by the owner; not sanity-checked.

In wave 49 five agents (three verifiers, two sweep agents) ended their turn while a long command of theirs still
ran: a sweep of two hours, a verifier script of forty minutes. Each hand-back reached the coordinator as a report
with no result, and each cost a resume by id with the same instruction again. Their briefs already said to wait
in the foreground with bounded loops and to hand back once; the sentence did not hold.

The idea: the `SubagentStop` hook (`.claude/hooks/emulator-stop.js` runs there today) refuses the stop while a
process the agent started is alive, with a line the agent reads: which command, its PID, and "wait for it with a
bounded foreground loop, then report". The agent goes on instead of yielding. What counts as "started by the
agent" needs a record the hook can read (the emulator lock already names its owner; a sweep's or a verifier
script's PID file could do the same).

Lever: a cost paid five times in one wave, and the reason the finding
`docs/findings/2026-11-01-stop-hook-kills-the-emulator-of-an-agent-that-yields-its-turn.md` exists at all.

## Open

- Whether a stop hook may hold an agent without a limit; a ceiling (the command's own timeout) and what happens
  at it.
- Whether this belongs to the base's hooks; then it is a report for Hatchery, not a change here.

Plan: [no-check: the hook is a file the pass adds] one pass, no Gradle (Opus-class: a hook every agent meets). Built
here as this project's own hook and reported to Hatchery in a `For the base: ` idea the task writes. The signal
exists: a `SubagentStop` whose input carries a non-empty `background_tasks` array is an agent yielding with work in
flight (T201; `.claude/hooks/emulator-stop.js` and `agent-meter.js` already read it). That array is session-wide
(the comment at `emulator-stop.js`'s yield branch), so the pass first records a real input and finds what ties a task
to the stopping agent; if nothing does, the hook reads the agent's own transcript (`agent_transcript_path`) for the
commands it started in the background and has no result for. (1) `.claude/hooks/hand-back-hold.js`, registered on
`SubagentStop` in `.claude/settings.json` before the two hooks there: while a command of this agent's still runs it
answers with the block decision and one line the agent reads (the command, its task id, "wait for it with a bounded
foreground loop, then report once; stop it by its id if it is not needed"). (2) The ceiling: `handBack.holds` in
`.claude/hooks/policy.json` (default 3 refusals per agent, counted in a state file beside the emulator locks); at the
ceiling the stop passes and the line goes to the coordinator as a `systemMessage`, so an agent is never held without
end. A process meant to outlive its agent (a live server) is started detached, as today, and is not in the array.
(3) Tests in `.claude/hooks/test-hooks.js` (a new group: a yield held with its line; an empty array passes; another
agent's task does not hold this one; the ceiling passes and reports; a malformed input passes). (4) Records: a dated
amendment to ADR 0035 (the coordinator writes it at the merge), a row in ADR 0038's departure table for the settings
line, one sentence in the `brief` skill's templates replacing the wait sentence that did not hold. Verify: a dry run
with a real subagent that starts a two-minute command in the background and tries to hand back. Out of scope: the
main session's own stops, killing anything, the cost budget in a brief (related).
