---
name: update-from-hatchery
description: Apply the base-owned changes of the Hatchery repository to a decanted or adopted project as one three-way patch from its recorded base line, resolving conflicts by the ownership map and the departure table. Ends with the brainstorm offer (the `brainstorm` skill). Use when asked to update from Hatchery, sync the base, or take base changes.
---

# Update from Hatchery

One procedure for every project, decanted or adopted: a three-way patch of the base-owned paths
from the project's recorded base line to the base's new commit (ADR 0016). Which paths are
base-owned is the ownership map `.claude/hooks/ownership.json` at the new commit; the helper
`.claude/hooks/ownership.js` prints every command and you run it verbatim. No merge, no joined
histories. Read the skill at `<sha>` first (step 2): this copy may predate the procedure.

Run every printed command in the Bash tool, never PowerShell: its pipe re-encodes the patch and
`git apply` fails every file with `patch does not apply`, leaving `git status` empty.

## Steps

1. Preconditions, stop at the first failure and say which:
   - A prepared update first: when `git branch --list hatchery-update` prints the branch and the
     current branch (`git branch --show-current`) is not `hatchery-update`, the base's workshop has
     prepared an update in a worktree of this checkout. Say so; step 2 reads it right after the
     fetch, before anything is applied, and the update never starts fresh beside it except where
     that paragraph says. On `hatchery-update` itself a wave is building the branch: skip this.
   - `git status --porcelain` is empty (commit first; `git apply --3way` refuses a dirty base file).
   - The relation to Hatchery: a base line,
     `FROM=$(grep -rhE "^Hatchery base: [0-9a-f]{7,40}" docs/design/decisions/ | head -1 | cut -d' ' -f3)`,
     else (tested in step 2, after the fetch) a merge-base with `hatchery/main` (a project decanted
     before ADR 0016, once), else stop and name the README prompt "Adopt the Hatchery practice".
     The line wins over a merge-base.
   - `node --version` works.
2. `git remote add hatchery https://github.com/jasondorjeshort/hatchery.git` if missing; `git fetch
   hatchery`; `S=$(git rev-parse hatchery/main)`. Without a base line, `FROM=$(git merge-base HEAD
   $S)`; if that prints nothing, stop as step 1 says. From here name the sha literally in every
   command: `git show <sha>:<path>`, never the branch name before the colon, which MSYS rewrites in
   Git Bash. Read `git show <sha>:.claude/skills/update-from-hatchery/SKILL.md` and follow that
   copy if it differs.

   Then, before anything is applied, the branch `hatchery-update` (an update the base's workshop
   prepared in a worktree of this checkout, `push-to-downstream` skill), skipped on that branch
   itself. Its state comes from one reader, the one the workshop's status pass runs (ADR 0038):
   `node .claude/hooks/update-branch-state.js` from the root, or, on a tree without that file,
   `git show <sha>:.claude/hooks/update-branch-state.js > <scratch>/update-branch-state.js` and
   `node <scratch>/update-branch-state.js`. It judges against `HEAD` in this checkout's own
   history, which holds the base's after the fetch, and prints one line, `hatchery-update:
   <state>`, then a `for the owner:` line where a removal is the owner's. By its state:
   - The reader exits non-zero (no state line): stop and report its stderr line; it is never
     `none`.
   - `none`: nothing changes.
   - `staged`: the worktree's git directory holds `hatchery-update-message.txt`. Commit the
     staged update there with that message, by the project's own rule; then read the branch again.
   - `in progress`, uncommitted files (or `status failed`) or commits by another hand on top:
     stop and report the line. Someone is working on that branch; nothing is applied beside it.
     Where the worktree's directory is gone, the second line is the owner's `git worktree
     prune`; print it, run it never, and stop.
   - `merged` whose tip is the commit this run merged, or the one its brief names as just merged:
     print its `Left for` lines (`git log -1 --format=%b <tip>`), take step 9's level, run step
     10's checks live, make step 12's offer, and go on from the new base line. The merge brought
     what `origin` held when the worktree was cut, as a pull would.
   - Any other `merged`, or `stale`: print both lines and go on; no agent runs the `for the
     owner:` command, and a stale branch is never merged.
   - `prepared`: its tip is an `Update from Hatchery` commit whose base line is ahead of the
     checkout's. First the one independent review (`.claude/agreement/one-review.md`): a
     `reviewer` reads what the branch adds over this checkout and its origin, `git log --oneline
     hatchery-update --not HEAD --remotes=origin` (the tip, and any earlier wave's commit under
     it). A run whose brief names that tip's sha as reviewed with no blocking finding goes straight
     to the merge; otherwise a subagent running this update stops here and reports the tip's sha
     for its coordinator to brief the review. A blocking finding stops the update, the branch
     unmerged. Then, step 1 holding here, the merge, `--ff-only` where `<Branch>` (the `Branch:`
     line) has not moved since, by the agent the project's policy lets merge (`git.integrate`;
     under the base's policy the `runner`, from a brief naming the tip's sha, and the main
     session). An updater the policy does not let merge stops and reports the reviewed sha; the
     run after the merge is briefed with that sha as just merged. A merge that conflicts is
     aborted (`git merge --abort`) and the update runs fresh in the checkout. After a merge, read
     the branch again: it reads `merged`, the commit just merged.
   - `stopped`: its tip is a `WIP:` commit. Finish that update in its worktree from the conflicts
     step, the finishing commit the ordinary one on top; then read the branch again.
   - `unread`: its base line, or this checkout's, is not a commit in this history. Stop and report
     the line; the owner says which line is wrong.
   Never start a second prepared update beside a staged or stopped one.

   The incoming list is `git log --oneline <FROM>..<sha>`; it goes in the commit body. On a tree
   without `.claude/hooks/ownership.js`, write it to the scratchpad with
   `git show <sha>:.claude/hooks/ownership.js > <scratch>/ownership.js`; "the helper" is then
   `node <scratch>/ownership.js` from the project root until the apply brings the file.
3. `the helper --command --ref <sha>` (add `--exclude '<pattern>'` for a path the project removed
   and has not yet put in `update.exclude`; single-quote a pattern that contains `*`). Run the one line it prints. Outcomes:
   - Nothing on stdout, `ownership: nothing to apply` on stderr: no path in the set changed. Go to
     step 6, or stop if the base line already is `<sha>`.
   - Exit 0, changed paths in `git status --porcelain`: applied clean. Step 6.
   - Exit 1, `U`, `AA` or `DU` entries, markers in files: conflicts. Step 4.
   - Exit 1, `git status --porcelain` empty: whole failure (or it ran in PowerShell: rerun in Bash).
     Step 5.
   - Exit 128 `No valid patches in input`: nothing to apply. Step 6.
   - The helper prints one `ownership:` line and exits 1 (malformed policy or map, no base line,
     `<sha>` predates the map): do what the line says; a policy that does not load is fixed with
     the Edit tool, since git is denied until it loads.
4. Conflicts: `git diff --name-only --diff-filter=U`. Per path, by class:
   - base-owned, no departure row: `git checkout <sha> -- <path>`. With a row in the project's
     departure table (its provenance ADR): `git checkout HEAD -- <path>`, row stays; if the base
     took the project's change, take the base's and delete the row. A row whose `Carry-back` cell
     is `carry-back/<slug> at <sha7>` is settled by the incoming commits, conflict or not
     (`git log <FROM>..<sha> --format='%h %s' --grep='carry-back/<slug> at <sha7>'`; the line is in
     the body, so the oneline list does not show it): a commit with subject `Carry-back: ...` and body line `Carry-back: <repo> carry-back/<slug> at <sha40>`
     is the base taking it (take the base's, delete the row); one with subject `Carry-back
     declined: <repo> carry-back/<slug> at <sha40>: <reason>` keeps the row and sets the cell to
     `none: <reason>` (`carry-back` skill, ADR 0019).
   - a base rename the project edited (`D <old>` with `UU <new>`): with a row,
     `git show HEAD:<old> > <new>` then `git add <new>`; without, `git checkout <sha> -- <new>`.
   - mixed (`settings.json`, `fitness.json`): hand-merge keeping both sides' entries, `git add`.
   - `AA` (a base addition colliding with a project file): report it; the project renames its
     file or takes the base's with `git checkout <sha> -- <path>`.
   A checkout clears the unmerged entry; no `git add` after it. Then
   `git grep -n "^<<<<<<<" -- .claude docs/hatchery LICENSE LICENSES` must be empty (it names tracked
   paths only, so an absent `docs/hatchery` is no error).
5. Whole failure: `the helper --per-path --ref <sha> [--exclude ...]`, run each printed line. A
   line that fails is reported with its entry and a disposition (a rename under its new path):
   - `D`, `does not exist in index`: already done, nothing to do.
   - `M` or `R`, `does not exist in index`: the project deleted the file; add the path to
     `update.exclude` (after step 7's policy check) or `git checkout <sha> -- <path>`.
   - `D` onto a modified file: `git rm <path>` unless it has a departure row ("kept: row"); never
     an exclude for a hook or skill.
   - `does not match index`: step 1 was skipped; stop, commit or stash, start over.
   - conflict markers: step 4 for that path.
6. `the helper --report --ref <sha> [--exclude ...]` with the same excludes; its sections go in the
   report, and these need an action:
   - `unclassified`: did not arrive; file an idea titled `For the base: ` (`brainstorm` skill) for
     Hatchery to classify.
   - `excluded`: seen, not applied; a guard fix to an excluded hook is the project's by hand.
   - `replaced sections`: read the base's new text against the project's replacement file under
     `.claude/project/`; update it or drop it and restore the import line.
   - `unimported`: add the import line to `CLAUDE.md`.
   - `collisions`: the `AA` list, resolved in step 4.
7. First update under this procedure (the tree ran an older skill), in this order: the apply
   (steps 3 to 5) brings `policy.js`, `ownership.js`, `imports.js` and `.claude/agreement/`;
   `node .claude/hooks/policy.js` must print the policy (else fix it with the Edit tool before
   anything); then in the same commit the migration edits in
   `git show $S:docs/hatchery/decisions/0016-migration.md` section 4 (`CLAUDE.md` to the project
   shape, the provenance ADR with its departure table); `update.exclude` only now, never earlier.
   Later updates skip this step.
8. Every update: set the `Hatchery base:` line in the provenance ADR to `<sha>`, only when every
   failed path has a disposition (excluded, taken, already done, kept: row); otherwise a path
   would drop out of every later diff unseen. On a first update the ADR is step 7's.
   Then the ideas this project leaves to the base (`brainstorm` skill, "After an update from the
   base"), in Bash from the root, with the sha written out:

   ```
   repo=$(basename -s .git "$(git remote get-url origin 2>/dev/null || pwd)"); E=$(mktemp)
   F=$(git log <sha> --format='%x01%h%n%B' | awk 'index($0, "\001") == 1 { h = substr($0, 2); next } /^Base-idea: / { sub(/[ \t\r]+$/, ""); print h "\t" $0 }')
   j=$(node .claude/hooks/queue-list.js ideas --json 2>"$E") || echo "base-idea: listing failed: $(head -1 "$E")"; rm -f "$E"
   [ -n "$j" ] && printf '%s' "$j" | node -e '
   let rows; try { rows = JSON.parse(require("fs").readFileSync(0, "utf8")); } catch (e) { console.log("failed -"); rows = []; }
   for (const r of rows) if (String(r.title).startsWith("For the base: ")) console.log(r.block + " " + r.file);
   ' | while read -r b f; do
     [ "$b" = failed ] && { echo "base-idea: listing failed: not JSON"; continue; }
     hit=$(printf '%s\n' "$F" | L="Base-idea: $repo docs/ideas/$f" awk -F'\t' '($2 "") == ENVIRON["L"] { print $1; exit }')
     n=$(grep -rlF -- "$f" docs/design/decisions/ | head -1)
     echo "base-idea: $f: ${hit:+filed }${hit:-kept} ($b${n:+, named in $n})"
   done
   ```

   `git rm` each file whose line ends `filed <sha7> (untriaged)`, and no other: the base has filed
   it, and the deletion rides in step 11's commit. `filed` is the whole `Base-idea:`
   line found as written in a commit of the base's history up to `<sha>`, compared as a string and
   never as a pattern. A line that ends `named in <path>)` is kept while that record names the file
   (a departure row's `Carry-back` cell, ADR 0019, would otherwise point at nothing); it goes at
   the first update after the record stops naming it. Every line that is not a deletion goes in
   the report as printed; `listing failed` or a block printed `?` means a file was not read, and
   nothing is deleted on its account.
9. The guard's level (ADR 0039, its contract section 10), only when the project's
   `.claude/hooks/policy.json` has no `git.refusals`: after the apply, once `node
   .claude/hooks/policy.js` prints `"refusals"` under `git` (the hooks in place know the key; an
   older or departing guard rejects it and denies every git command, so until it prints, write
   nothing and report it). The main session asks the question of the `decant` skill's step "The
   guard's level" once, in those words, and writes the answer and the role keys of that step's
   table. Here the project's role keys are its own: any of the three it already sets is shown to
   the owner beside the row's and kept unless the owner says otherwise. A subagent running this
   update asks nothing and writes nothing, and puts `git.refusals: not set` in its report for the
   coordinator to ask. No answer leaves the key and the role keys as they were, so the project
   keeps the role keys, or `policy.js`'s defaults, it had. The key and the role keys ride in step
   11's commit. Where no step-11 commit follows (the merged path of step 2, step 3 stopping because
   the base line already is `<sha>`, or the coordinator writing it after a subagent reported
   `git.refusals: not set`), they get a commit of their own from the `runner`, subject `Set
   git.refusals to <level>` (`Set git.refusals to <level> and its role keys` where role keys are
   written), once the hooks that know the key are in place.
10. Checks, each must pass or be reported verbatim: `node --version`;
   `node .claude/hooks/usage-gate.js < /dev/null` exits 0; the two lines of pusher check 7 print no
   `FAIL`: `--cap-check` over the docs and
   `node .claude/hooks/policy.js --claude-check` (their `WARN` lines are sizes and stale map lines:
   the report carries them verbatim and nothing waits on them, with the pointer for each: a
   `docs/handoff/` tree whose `docs/HANDOFF.md` still imports its streams by `@handoff/` lines, or
   loads over the guideline, gets `.claude/skills/handoff/split.md`, Migrate, which the coordinator
   schedules; a file over a size guideline gets `.claude/skills/handoff/size.md`); every `.claude/skills/*/SKILL.md` and
   `.claude/agents/*.md` starts with frontmatter; `.claude/settings.json` parses and keeps the
   project's hook entries; the project's test and lint commands, if it defines them.
11. Commit from the agent policy allows (the `runner` below HOLD, the main session at any level),
   subject `Update from Hatchery <FROM7>..<sha7>`, body the incoming list. Do not push; pushing
   goes through the `commit` skill's Pushing section.
12. The brainstorm offer (`brainstorm` skill, "After an update from the base"), once step 11's
   commit exists: every update ends in one, at HOLD too and never at STOP, and it does not count as
   the session's prompted offer.
   Whoever ran steps 1 to 11 lists up to nine candidates, one line and an anchor each, each marked
   `base` (a friction or a gap in a base-owned file that this update showed) or `project` (what the
   incoming changes suggest for the project's own rules, policy, skills and docs); a subagent puts
   them in its report, since only the coordinator can ask the owner. A defect is not a candidate:
   it is filed as before. An update that stopped before step 11 makes no offer.

## Report

- `FROM`, `<sha>`, the incoming commits; paths applied cleanly, resolved by rule, kept by row.
- Every failed path with its disposition; departure rows written; excludes added.
- The `--report` sections, the actions taken for each, and check results (failures verbatim).
- What the project should act on: new skills, changed hooks or agreement text, new ADRs to read.
- The ideas left to the base: step 8's lines, and which files were deleted.
- The level: step 9's answer as written, or `git.refusals: not set` and why.
- Defects this update showed in a base-owned file, one line and an anchor each: the coordinator
  files each as before, without an offer, titled `For the base: ` unless the project is fixing it
  itself.
- Up to nine candidates for the offer, one line and an anchor each, marked `base` or `project`
  (step 12). The coordinator makes the offer in the turn in which it reports this update to the
  owner.

## Rules

- Never `--force`, never rewrite history, never resolve by discarding the patch silently.
- Never `git merge` and never join histories; the helper's command is the only way the base arrives.
- A conflict that fits no rule above: stop, leave the files in place, ask with both versions quoted.
