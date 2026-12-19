# A change to the base

The steps of one change to the Hatchery base, made from its workshop once the gate of `SKILL.md`
holds. The base's clone is `hatchery/`; the workshop's own `.claude/` and `docs/hatchery/` are its
installed copy and are never edited for a base change (`SKILL.md`, "The two copies").

1. Intake: an ordinary idea in the workshop's `docs/ideas/` (its README, "Before adding"), anchored
   to the base files it names by `hatchery/<path>`. A downstream project's request arrives the same
   way (`pull-from-downstream` skill, `land.md`, "Filing a downstream project's idea").
2. Triage, in the workshop (`triage` skill, with the lines of `SKILL.md` that a workshop replaces).
3. A major choice (the `major-decisions` agreement section): a proposal and its critic review in
   the workshop's `docs/design/proposals/` (`proposal` skill). The proposal stays there.
4. The record, on the side ADR 0031 item 8 names: a decision a shipped file cites, or that changes
   what a project receives or must do, is the base's, written in
   `hatchery/docs/hatchery/decisions/` with the number `SKILL.md` gives for `adr` step 1 and indexed
   in that directory's README; a decision about how this base is developed is the workshop's own,
   in its `docs/design/decisions/`. A base record names no downstream project, account or machine,
   and its `Record:` or `Evidence:` line names a file kept in the base's workshop without its path.
5. The build under `hatchery/`, from a brief that names every file by its `hatchery/<path>` and has
   the agent open the first with the Read tool (which loads the base's own `CLAUDE.md` and rules).
   One writer at a time: one brief that edits `hatchery/` is out at any moment, and its files are
   committed before the next goes out.
6. The test command: `cd hatchery && node .claude/hooks/test-hooks.js`, with the base's other
   checks where the change touches them (`node .claude/hooks/ownership.js --check`, the two lines of
   pusher check 7, `node .claude/hooks/queue-list.js <dir> --check` for the three queues), each run
   after `cd hatchery &&`.
7. The commit, by the committing agent of the base's policy, with `git -C hatchery commit`. The
   message names no workshop and no downstream project outside a landing or filing line
   (`pull-from-downstream` skill, `land.md`). A commit that takes a project's carried-back change
   another way than its landing (the change rebuilt, or answered within a wider fix) carries the
   landing's line in its body, `Carry-back: <repo> carry-back/<slug> at <sha40>`, the sha the
   departure row's cell names written out whole, so the project's update finds it
   (`update-from-hatchery` skill, its conflicts step, "A landed row"). The workshop's own files of the change (the idea's
   deletion, a proposal, a workshop record) are committed in the workshop.
8. One review of the base's unpushed commit and of the workshop's (`one-review` agreement section):
   one reviewer, both ranges, the base's handoff back at its fixed text.
9. The push: a fresh pusher's, launched from the workshop session with the `commit` skill's brief
   for a repository of its own, for `hatchery`. It runs the base's own check list inside
   `hatchery/` and pushes with the single call
   `git -C hatchery push origin <checked-sha>:refs/heads/main`. The guard, the agent file and the skills that judge this push are
   the workshop's installed copies, so a change to one of them governs pushes only after step 10; a
   change to a hook, the status line or `settings.json` is exercised through its seam before the
   push (`cd hatchery && node .claude/hooks/test-hooks.js --input <file> <hook>`), and step 10 is
   its first live run. No main session pushes the base.
10. Then `update-from-hatchery` in the workshop, which brings the change into its installed copy
    and bumps its base line; `node .claude/skills/workshop/check.js` passes after it.
11. Then the status pass of the `push-to-downstream` skill, and its lines in the report. It
    launches nothing; a wave waits for the owner's word for that wave.
