## Usage gating (hard rule)

Plan limits are the 5-hour session meter and the weekly meter (`/usage`). The status line shows
both and flags HOLD and STOP at the thresholds in `.claude/hooks/policy.json` (`node
.claude/hooks/policy.js` prints them; a project sets its own there, never in the JS). The
`usage-gate` hook refuses new subagent launches, and a `SendMessage` that would resume or message
an agent, from HOLD, whoever calls, except a report to `main` or a message-less notify, which
always pass; it never blocks Bash. From HOLD: no new subagents or tasks, let in-flight agents
finish, run the `handoff` skill, commit from the main session. Weekly HOLD: no new work without
the owner's override. STOP: commit work in progress with a `WIP:` message, end the turn. What
follows per meter (wait for the reset, or stop and report) is in
`.claude/skills/handoff/hold.md`; read it at the first deny. Lifting a HOLD early is the owner's
override grant (ADR 0006); how the meters reach the hook: `docs/hatchery/decisions/0002-hook-specs.md`.

Meters show only on Pro and Max plans, after the first response; on `n/a`, run `/usage` first.
Some accounts have no 5-hour meter: the status line then shows `7d` alone and the gate reads `5h n/a`;
a `fiveHour` threshold never trips, and only the weekly meter is judged.
