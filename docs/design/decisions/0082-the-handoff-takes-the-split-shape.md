# 0082. The handoff takes the split shape: one stream per workstream under a generated map

Date: 2026-12-08
Status: accepted

Record: the owner's decision of 2026-12-08, given during the update from the base dc4c638..da09e2a
(its commit 1a910bb2, "Left for this project"); Hatchery's ADR 0015 (`docs/hatchery/decisions/0015-handoff-shape-at-decant.md`)
and ADR 0030 with its sibling (`0030-startup-context.md`, `0030-handoff-map.md`); the skill text
`.claude/skills/handoff/split.md`.

## Context

Hatchery's ADR 0015 chooses the handoff's shape by writer count: "Will more than one session work
this branch at the same time?" Yes means the split shape; a single-file project switches the day a
second parallel session opens on its branch, recorded in a one-page project ADR. This project had
kept the single file since its adoption, read as one coordinator plus implementers in task
worktrees. The owner, 2026-12-08: several sessions in two checkouts work `main` at once, and the
question had been misread as one about worktrees. The parallel sessions were already visible: a
wave's coordinator in one checkout and a chores or update session in the other edited the handoff
and the board within the hour, and each push was refused until the other's commits were read (the
idea `docs/ideas/2026-11-24-one-line-says-which-session-holds-the-wave.md`, its Came-up-again line
of 2026-12-05). This record is the switch ADR 0015 item 2 asks for, naming the day.

## Decision

- From 2026-12-08 the handoff is in the split shape of `.claude/skills/handoff/split.md`, as the
  base writes it: `docs/HANDOFF.md` is the map (the base's fixed lines above the marker, the
  generated stream lines below it, no `Updated:` line, no `@` line), and each workstream has a
  file `docs/handoff/<stream>.md` with `Updated:`, `Summary: <state>; <clause>`, `## Now`,
  `## Next` and an optional one-line `Waiting:`. No `README.md` in `docs/handoff/`.
- This project's own lines go in the stream, not the map: the `Resume:` line (the files a fresh
  session reads), and where a stream needs them, a `## For the owner` section that details its
  `Waiting:` line (never a heading starting "Waiting", which the map script does not read) and a
  `## Open findings` section annotating the findings that stream acts on.
- The first two streams: `waves.md` (the waves of the board, which carried the whole single file
  of 2026-12-08) and `base-updates.md` (updates from the base and what each leaves here, with the
  `For the base:` ideas kept in this checkout).
- `CLAUDE.md` still names `docs/HANDOFF.md` as what a coordinator reads on start, resume and after
  a compaction; the map then says to read the stream it works on. Neither is imported.
- The handoff skill's departure row in ADR 0038 names the split shape; `.claude/rules/docs.md`
  takes the base's split-shape lines (the size bullet, the `docs/handoff/` index exception, the
  content rule).
- Fold-back is `split.md` step 6: one session alone for a month, one commit, one line here.

## Consequences

- Two sessions edit different stream files, so a parallel rebase no longer conflicts on the
  handoff unless they share a stream, which is then the signal to split it or hand it to one session.
- A coordinator reads two files on start instead of one; the map loads nothing, so subagents pay
  nothing more.
- A stream is closed by `git rm` in the commit that finishes its work, and a stream not updated in
  a working week is a triage question (`split.md` step 4).
- Supersede when fold-back fires, or when the base changes the split shape's contract (Hatchery's
  ADR 0030 sibling, section 7).

## Amendment 2026-12-20: one stream per wave

The owner, 2026-12-20: "Let's move it to one handoff stream per wave." The single `waves.md` stream was rewritten whole by
the running wave's coordinator at every stop, so the next wave's coordinator, planning in the other checkout, kept its
plan in a gitignored file and relayed it by message until the close. From 2026-12-20 each wave has its own stream,
`docs/handoff/wave-NN.md` (`waves.md` became `wave-59.md`; `wave-60.md` opened the same day). The next wave's coordinator
opens and pushes its stream whenever its plan is ready; at a close the closing coordinator carries the standing lines
(machine rules, the meter, Later, For the owner, Open findings) into the next wave's stream and removes its own (the
`wave` skill, Resume step 1 and Close step 4). The board is unchanged: the move recipe's 300-line check still keeps
the next wave off `docs/TASKS.md` until the closed wave moves.

Predictions (the trigger scan reads these):
- Prediction, check by 2027-01-08: no push in the month is refused over a conflict on `docs/HANDOFF.md`
  itself, only on a shared stream file.
