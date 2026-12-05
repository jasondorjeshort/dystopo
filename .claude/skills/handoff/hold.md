# At HOLD or STOP: what follows, per meter

A project whose `CLAUDE.md` imports `.claude/project/usage-gating.md` follows that file where the two differ.

The rule (the meters, the thresholds, what the gate refuses) is `.claude/agreement/usage-gating.md`.
These rows say what follows the handoff and the commit; read them at the first deny.

| Usage (the worse meter, each judged against its own thresholds) | Behavior |
|---|---|
| HOLD on the session meter, the weekly meter below HOLD or its HOLD lifted by an override | No new subagents or tasks; let in-flight agents finish, run the `handoff` skill and commit from the main session; report to the owner first, quoting the gate's deny line, pool advice included (ADR 0011), so the owner can switch accounts instead of waiting; then schedule one wake-up for the session window's reset time (`five_hour.resets_at` in the session's usage file `~/.claude/usage-state/<session_id>.json`, ADR 0011; `/usage` prints the same time) with a one-shot `CronCreate` set two minutes after `five_hour.resets_at` (a wake-up on the exact minute can fire early and be refused), do nothing until it fires, and on waking run `/usage` and resume from the handoff. A session without a scheduler stops as the weekly row says. The override grant (ADR 0006) lifts the HOLD without waiting. |
| HOLD on the weekly meter, below any STOP (when the policy sets one) | No new work, subagents or tasks, unless the owner's override grant lifts HOLD (ADR 0006). Otherwise let in-flight agents finish, run the `handoff` skill, commit from the main session, then stop and report. When the gate's deny named another account with room (`usage.pool`, ADR 0011), the report says so; the next session is the owner's to start there. Accounts change at session boundaries, never under a running session. |
| STOP and above (when the policy sets one) | Stop. Run the `handoff` skill, commit in-progress work from the main session with a clear WIP message, end the turn. |
