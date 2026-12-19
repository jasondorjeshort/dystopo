# Landing a carry-back, and filing a downstream project's idea

The base's side of the `carry-back` skill (ADR 0019), run from the workshop's root once the gate of
`SKILL.md` holds. The repository is the base's clone at `hatchery/`: every `git` command below
takes `-C hatchery`, or runs after `cd hatchery &&` in the same Bash call. Run every command in the
Bash tool, never PowerShell (its pipe re-encodes a patch). Write every sha literally in `git
worktree`, `git commit` and `git push`: the guard denies a variable there (rule 19). What a
downstream project sees of all this, the commit forms and the refusal texts, is the `carry-back`
skill's "What the base does"; keep them exactly.

## Land

1. Coordinator: `git -C hatchery status --porcelain` is empty; one pending branch per brief (the
   queue lists them, `SKILL.md`); `U=$(git -C ../<dir> remote get-url origin)` for a downstream
   checkout beside the workshop, or, for a project the queue line names by a line of the machine's
   downstream list (ADR 0029), that directory in place of `../<dir>`, or the listed URL itself. The
   brief names `<dir>`, `<slug>`, the URL and the workshop's `docs/ideas/` files the change
   completes.
2. Coder: `git -C hatchery fetch "$U" carry-back/<slug>` (writes only `FETCH_HEAD`; never merge
   it); `B=$(git -C hatchery log -1 --format=%b FETCH_HEAD | sed -n 's/^Carry-back-base: //p')`.
   Refuse, and report the line for the project, when any of these holds:
   - `B` is empty, or `git -C hatchery merge-base --is-ancestor "$B" main` fails, or a commit of
     `git -C hatchery rev-list FETCH_HEAD --not "$B"` lacks the line: `cd hatchery && for c in $(git rev-list FETCH_HEAD --not "$B"); do git log -1 --format=%b "$c" | grep -qx "Carry-back-base: $B" || echo "$c"; done`
     prints a sha. Refusal: `carry-back: the range is not one carry-back's own`.
   - `git -C hatchery merge-base --is-ancestor "$B" FETCH_HEAD` fails: the branch was cut from
     another sha than the one it names, and its diff from `$B` would revert what `main` did since.
     Refusal: `carry-back: the branch is not cut from its Carry-back-base <B>`.
   - The path check of the `carry-back` skill's Send step 5 refuses, with the map at `$B`: its
     command run after `cd hatchery &&`, with `"$B" FETCH_HEAD` for the range and `"$B"` as the last
     argument. The refusals are the same two texts.
3. Coder, in Bash: `cd hatchery && git diff -M --binary "$B" FETCH_HEAD | git apply --3way`.
   - Exit 0: applied and staged.
   - Exit 1 with `U` entries: resolve per file as the update procedure's conflicts (ADR 0016): the
     project's hunk where it is the carried change, `main`'s where `main` moved on; `git add`.
   - Exit 1 with an empty `git status --porcelain` (a file `main` deleted, `does not exist in
     index`): apply per path. For each entry of `git diff --name-status -M "$B" FETCH_HEAD`, run
     `git diff -M --binary "$B" FETCH_HEAD -- '<path>' | git apply --3way` (a rename names both
     paths), each after `cd hatchery &&`. Name each path that does not apply, with why, for the
     landing body.
4. Reviewer: the one independent review, of `git -C hatchery diff --cached` and the fetched
   messages (`git -C hatchery log FETCH_HEAD --not main`), for the base's constraints: ADR 0013
   surfaces, downstream assumptions in fixtures and thresholds, the docs rule (a project's name in
   living text), the claims in the message; a change under `.claude/agreement/` or `.claude/rules/`
   is a rule change, refused at review (the path check passes it as base-owned) and filed as an
   idea in the workshop's `docs/ideas/` instead; so is a branch whose only entries are records under
   `docs/hatchery/` (ADR 0019 item 1: a record moves only with the base change it describes); an
   `M` on `docs/reference/README.md` or `docs/design/decisions/README.md` (the path check's (b) lets
   it through, but both are project-owned) is refused;
   blocking by rule as the agent file says. Fixes go to the coder's working tree under `hatchery/`.
   Nobody pushes to or force-pushes a downstream project's branch.
5. Runner: `cd hatchery && node .claude/hooks/test-hooks.js` passes; delete the workshop's
   `docs/ideas/` files the brief names (committed in the workshop, by its own commit); one commit in
   the base from a message file (`git -C hatchery commit -F <file>`):

   ```
   <the branch commit's subject>

   <the branch commit's body above its trailers, Carry-back-base line included>
   Dropped: <path> (<why>)                       (one per path, only when any)
   Changed at review: <what> (ADR NNNN)          (optional: a review changed what the message describes)
   Carry-back: <repo> carry-back/<slug> at <sha40 of FETCH_HEAD>

   Co-Authored-By: <each of the branch's lines>
   Co-Authored-By: <the coder's, when the review changed the tree>
   ```

   The message must keep `carry-back/<slug> at <sha>` and the `Carry-back:` subject prefix: the
   queue finds the landing by `git log --grep` on them. A base commit that takes the change another
   way keeps its own subject and carries the whole `Carry-back:` body line instead (`workshop`
   skill, `change.md` step 7), which the queue and the project's update read as a landing too.
6. The push: the `workshop` skill's `change.md`, the push step. The scans read the landing under
   the base's policy like any commit; that is why the landing is a fresh commit and the project's author is never kept. A
   declined carry-back (a refusal in step 2, or a blocking finding the coordinator does not route
   back) is one empty commit by the runner instead of a landing, pushed the same way:
   `git -C hatchery commit --allow-empty -m "Carry-back declined: <repo> carry-back/<slug> at <sha40>: <reason>"`.
7. The project's next update (the `update-from-hatchery` skill, conflicts step) finds the landing
   or decline commit in its incoming log: on a landing it takes the base's version on the rowed
   path and deletes the row; on a decline it sets the cell to `none: <reason>`. Nothing is relayed
   by hand.

PR 1, this once: steps 2 to 6 with `git -C hatchery fetch origin task/T117-integrate-and-elision`
and `B=$(git -C hatchery rev-parse 749377e)`; its commit predates the `Carry-back-base:` line, so
that check is waived for it alone, and it lands as one commit whose `Carry-back:` line names the
downstream project the coordinator's brief gives and `task/T117-integrate-and-elision at <sha40>`.
Then the pusher writes the closing comment, naming the landing sha, to a file;
`cd hatchery && node .claude/hooks/privacy-scan.js --text <file>` must exit 0; then
`gh pr comment 1 --body-file <file>` and `gh pr close 1`, run from `hatchery/`. Deleting the branch
is the owner's (guard rule 2). Any later text that leaves through `gh` goes the same way: a file,
`--text`, then `gh` (ADR 0018 as amended; `gh` is outside the guard).

### Rules

- Never `git merge` or `git pull` a carry-back; `FETCH_HEAD` is applied as a diff only.
- Never keep the project's author or commit: the landing is the base's own commit.
- A branch carrying several changes is landed as several commits or declined.

## Filing a downstream project's idea

A request without a diff, a question, or a change to a rule, an agreement file, a decision or a
promised surface (ADR 0013) is not a carry-back: in the project it is an idea titled
`For the base: ` (`brainstorm` skill), and the queue lists the pending ones (`SKILL.md`). Filing
one: write it in the workshop's `docs/ideas/` against the base files it names (by their
`hatchery/<path>`), under a title without the prefix and naming no downstream project, or add it
as an entry to the workshop idea that already says it, and commit that in the workshop. After the pass, one empty
commit in the base by the committing agent:

```
git -C hatchery commit --allow-empty -F <file>
```

with the subject `Base ideas filed` and a body of one line per project's file filed in the pass,
`Base-idea: <repo> docs/ideas/<file>`, each on a line of its own, with `<repo>` and `<file>`
exactly as the queue line prints them. That line is how the queue reads the file as filed and how
the project's next update knows to delete its copy: both compare the whole line as a string, so a
changed character is a file never filed. The commit is pushed by the push step of the `workshop`
skill's `change.md`.
