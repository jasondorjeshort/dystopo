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
     print its `Left for` lines (`git log -1 --format=%b <tip>`), take the level step's level, run
     the checks step live, make the offer step's offer, and go on from the new base line. The
     merge brought what `origin` held when the worktree was cut, as a pull would.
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
   - base-owned, no departure row: `git checkout <sha> -- <path>`; a base rename the project
     edited (`D <old>` with `UU <new>`): `git checkout <sha> -- <new>`.
   - base-owned with a row in the project's departure table (its provenance ADR), a rename's
     `<new>` included: the fold, never `git checkout HEAD -- <path>`; the row stays (ADR 0040).
     The fold is always the incoming helper's (the tree's copy may be excluded and older, or rowed
     and marked): `git show <sha>:.claude/hooks/ownership.js > <scratch>/ownership.js` once, then
     `node <scratch>/ownership.js --fold <path>` from the root. In the project's own session,
     first write HEAD's copy of each rowed script the live guard loads on every Bash call
     (`.claude/hooks/git-guard.js`, `policy.js`, `shell-parse.js`) to the scratchpad, `git show
     HEAD:<path> > <scratch>/<name>`, for the restore in Rules. The fold writes the base's clean
     hunks with HEAD's side of each conflict hunk, stages the path, and prints `fold: <path>: <n>
     hunks kept at HEAD`, then each kept hunk's line in the file (`hunk <i> of <n> at line <L>,
     <k> lines`) and its three sides as `git merge-file --diff3` marks them, `HEAD`, `base` and
     `incoming`, diffed with histogram (git 2.44 or later), so they may pair otherwise than the
     apply's markers. Any other exit than 0 is a stop (Rules).
     The path then holds no marker and is not yet settled: each kept hunk is settled by hand, in a
     script and in prose alike, from its three sides and the rows that name the path. Read each
     kept hunk's incoming side first: when it is other code, not an edit of the hunk's `base`
     lines, the base moved that block and its copy stands elsewhere in the file (histogram makes
     this rarer, not impossible); merge the project's edit into that copy and take the incoming
     side here, or HEAD's side drops that code and the block lands twice. Lines a
     living row describes stay; lines of a landed row (below) become the base's; lines no row
     describes are the base's; a line whose row is in doubt is read as rowed. So each hunk ends
     merged (the base's lines laid in beside the rowed lines), taken (the base's side whole), or
     left (HEAD's side whole) where the base's change and the row cannot both stand, a choice that
     is the project's and is named (the base-line step). Fold and settle the harness,
     `.claude/hooks/test-hooks.js`, first and leave none of its hunks: a base case not taken is a
     check the gate no longer makes. A kept hunk in a script (a `.js` file under `.claude/`, or a
     file under `.claude/hooks/git/`) is `coder` work; a lighter agent running the update stops
     there and reports the `fold:` lines for its coordinator. After the hand edits, `git add --
     <path>`, then the remainder: every line `git diff <sha> -- <path>` shows belongs to a living
     row or to a named left hunk.
   - A landed row: one the incoming commits settle, conflict or not. A row whose `Carry-back` cell
     is `carry-back/<slug> at <sha7>` is looked up by
     `git log <FROM>..<sha> --format='%h %s' --grep='carry-back/<slug> at <sha7>'` (the line is in
     the body, so the oneline list does not show it): a commit with subject `Carry-back: ...` and
     body line `Carry-back: <repo> carry-back/<slug> at <sha40>` is the base taking it, as is a
     base change that took the project's change (it carries the same body line, the `workshop`
     skill's commit step). When the lookup finds no commit, read the range before keeping the row:
     `git log <FROM>..<sha> -- <path>` and those commits' diffs on the path, since an older base
     commit may have taken the change without the line. A row on a path the ownership map gives
     the project has no base file in the apply set, whatever file the base holds there: delete the
     row, leave the path as it is, and carry `Left for this project: row <n> landed as <sha7>;
     <path> is the project's to edit`. On a base-owned path, when no other row names it, take the
     base's whole file (`git checkout <sha> -- <path>`) and delete the row; otherwise fold the
     path where it conflicts, take that row's lines, delete only that row, and read the remainder
     against the rows that stay. A commit with subject
     `Carry-back declined: <repo> carry-back/<slug> at <sha40>: <reason>` keeps the row and sets the cell to `none: <reason>`
     (`carry-back` skill, ADR 0019). A landed row leaves the project's `carry-back/<slug>` branches
     (`git branch --list 'carry-back/<slug>*'`), their worktree (`git worktree list`) and any idea
     file that planned it in place; the report lists them, and deleting any of them stays the owner's.
   - A row the base answered with a different mechanism than the project's change (a project rule
     that an incoming record answers another way) is neither the base taking the change nor kept:
     the row stays as it is, a conflict on its path is folded as above, and the commit body and the
     report carry `Left for this project: row <n> and <record> answer the same need`; pick neither.
     A hunk so left in a script stops the update at the gate (step 8).
   - mixed (`settings.json`, `fitness.json`): hand-merge keeping both sides' entries, `git add`.
   - `AA` (a base addition colliding with a project file): report it; the project renames its
     file or takes the base's with `git checkout <sha> -- <path>`.
   A checkout or a fold clears the unmerged entry; no `git add` after a checkout. Then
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
8. The gate (ADR 0040, item 5), before the base line moves, whenever the scripts in the tree are a
   set nobody has run. It fires when both of these print a path, in Bash from the root with the
   shas written out: `git diff --name-only <FROM> <sha> -- '.claude/*.js' .claude/hooks/git` (the
   range changed a script) and `git diff --name-only --diff-filter=M <sha> -- '.claude/*.js'
   .claude/hooks/git` (a script here differs from the base's blob: rowed or edited; a script the
   project removed does not fire it).
   Otherwise the report says `gate: not fired`.
   - The probes, seconds each, after the folds and again after every hand edit to a script; each
     must exit 0: `node .claude/hooks/policy.js`; `node .claude/hooks/privacy-scan.js --text
     <file>` on a file in the scratchpad holding the one line `hello`; `node
     .claude/hooks/git-guard.js --explain 'git push origin HEAD' < /dev/null` (a deny is a pass;
     an internal error exits 1).
   - A hunk step 4 settled as left in a script (a row answered another way's included; a script is
     any path the two diffs above can name: a `.js` file under `.claude/`, or a file under
     `.claude/hooks/git/`): the base's cases test the base's side of such a hunk, so the harness is
     expected to fail. The probes still run. Then the harness is not run, and the update stops here
     (Rules) with the line `gate: harness not run: a left hunk in <path> is expected to fail it`,
     every such path named, comma-separated, and each left hunk's line of the base-line step
     (`Left for this project: <path>:<line>: base hunk not taken, <FROM7>..<sha7>: <why>`) in the
     report and, in a wave, the `WIP:` body. One exception, never a wave's: the project's own
     session, judging that no case tests the hunk, may run the harness anyway; when it passes, the
     update goes on as before with the hunk named as left, and when it fails, this is the stop, its
     failing lines verbatim. Merging or taking the hunk is the project's choice; once it is made,
     the gate runs again.
   - Then the harness in full, `node .claude/hooks/test-hooks.js`, with no failing case; `--only`
     serves while fixing, and the run that counts is whole. A tree with no harness is gated by the
     probes alone, and the report says `harness: absent`.
   - A failing probe or case is traced to the hunk it comes from, and that hunk is merged again.
     `node --check` is no part of the gate: a fold can keep a use and drop its declaration and
     still parse.
   - One exception, never a wave's: the project's own session may finish over a case that fails
     the same way on the commit the update started from, named so in the commit body.
9. The base line, every update: set the `Hatchery base:` line in the provenance ADR to `<sha>`,
   only when every failed path has a disposition (excluded, taken, already done, kept: row), every
   kept hunk of a folded path is merged, taken or named as left, and the gate passed where it
   fired; otherwise a path would drop out of every later diff unseen. On a first update the ADR is
   step 7's. The commit body and the report carry, per folded path, `Left for this project:
   <path>: hand-merged, <n> hunks (<m> merged, <t> taken, <l> left); review against its rows`,
   and per left hunk `Left for this project: <path>:<line>: base hunk not taken,
   <FROM7>..<sha7>: <why>`, and per row step 4 left as answered another way
   `Left for this project: row <n> and <record> answer the same need`. Short of that, the update is a stop (Rules) and goes no further.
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
   it, and the deletion rides in the commit step's commit. So do the edits to what names it, which
   `grep -rlF -- <file> docs/ideas/` lists: its row in `docs/ideas/README.md` where the project
   keeps an index there, each other idea's `related:` entry for it, and a line of another idea that
   points at it; each edit drops the name and changes nothing else. `filed` is the whole
   `Base-idea:` line found as written in a commit of the base's history up to `<sha>`, compared as a string and
   never as a pattern. A line that ends `named in <path>)` is kept while that record names the file
   (a departure row's `Carry-back` cell, ADR 0019, would otherwise point at nothing); it goes at
   the first update after the record stops naming it. Every line that is not a deletion goes in
   the report as printed; `listing failed` or a block printed `?` means a file was not read, and
   nothing is deleted on its account.
10. The guard's level (ADR 0039, its contract section 10), only when the project's
   `.claude/hooks/policy.json` has no `git.refusals`: after the apply, once the guard in place
   reads the level. The probe, from the root: `node .claude/hooks/git-guard.js --explain 'git
   status'`. It passes when all three hold: exit 0, `"decision": "allow"`, and `"level"` one of
   `"strict"`, `"balanced"`, `"broad"`; a `"level"` field alone is no pass (a malformed policy
   prints `"level": null`). It asks the guard, not the loader: a guard kept at HEAD under a
   departure row can load a new `policy.js` that prints the key and still never apply it, and an
   older guard has no `--explain` or no `level`. When the probe fails, nothing is written, and the
   report carries one line. Where it printed `"level": null` (a deny, rule `policy`): `git.refusals:
   not written: the policy does not load (<the reason's parenthesis>)`; the policy is fixed first.
   Otherwise: `git.refusals: not written: the guard in place does not read the level`, with
   `(departure row: <the row's path and reason>)` after it where the departure table has a row for
   `.claude/hooks/git-guard.js`. The probe asks the guard alone, while the judge route and the
   tripwire the Balanced answer promises are `privacy-scan.js`'s (ADR 0039's contract, section 11,
   names `git-guard.js`, `privacy-scan.js` and `policy.js`). So where it passes and the departure
   table has a row for `.claude/hooks/privacy-scan.js` or `.claude/hooks/policy.js`, or the
   base-line step left a hunk of any of the three in a `Left for this project:` line, the level is
   still asked and written, and the report carries one line per such path: `git.refusals: <path>
   is kept as the project's (<the row's reason, or its Left for line>); the level may not apply
   there`, which the main session shows beside the question. Once it passes, the main session
   asks the question of the `decant` skill's step "The guard's level" once, in those words, and
   writes the answer and the role keys of that step's table. Here the project's role keys are its own: any of the three it already sets is shown to
   the owner beside the row's and kept unless the owner says otherwise. A subagent running this
   update asks nothing and writes nothing, and puts `git.refusals: not set` in its report for the
   coordinator to ask. No answer leaves the key and the role keys as they were, so the project
   keeps the role keys, or `policy.js`'s defaults, it had. The key and the role keys ride in the
   commit step's commit. Where no such commit follows (the merged path of step 2, step 3 stopping because
   the base line already is `<sha>`, or the coordinator writing it after a subagent reported
   `git.refusals: not set`), they get a commit of their own from the `runner`, subject `Set
   git.refusals to <level>` (`Set git.refusals to <level> and its role keys` where role keys are
   written), once the probe passes.
11. Checks, each must pass or be reported verbatim: `node --version`;
   `node .claude/hooks/usage-gate.js < /dev/null` exits 0; the two lines of pusher check 7 print no
   `FAIL`: `--cap-check` over the docs and
   `node .claude/hooks/policy.js --claude-check` (their `WARN` lines are sizes and stale map lines:
   the report carries them verbatim and nothing waits on them, with the pointer for each: a
   `docs/handoff/` tree whose `docs/HANDOFF.md` still imports its streams by `@handoff/` lines, or
   loads over the guideline, gets `.claude/skills/handoff/split.md`, Migrate, which the coordinator
   schedules; a file over a size guideline gets `.claude/skills/handoff/size.md`); every `.claude/skills/*/SKILL.md` and
   `.claude/agents/*.md` starts with frontmatter; `.claude/settings.json` parses and keeps the
   project's hook entries; the project's test and lint commands, if it defines them.
12. Commit from the agent policy allows (the `runner` below HOLD, the main session at any level),
   subject `Update from Hatchery <FROM7>..<sha7>`, body the incoming list and the base-line step's
   `Left for this project:` lines. Do not push; pushing goes through the `commit` skill's Pushing
   section.
13. The brainstorm offer (`brainstorm` skill, "After an update from the base"), once the commit
   step's commit exists: every update ends in one, at HOLD too and never at STOP, and it does not
   count as the session's prompted offer.
   Whoever ran the steps up to the commit lists up to nine candidates, one line and an anchor each, each marked
   `base` (a friction or a gap in a base-owned file that this update showed) or `project` (what the
   incoming changes suggest for the project's own rules, policy, skills and docs); a subagent puts
   them in its report, since only the coordinator can ask the owner. A defect is not a candidate:
   it is filed as before. An update that stopped before the commit step makes no offer.

## Report

- `FROM`, `<sha>`, the incoming commits; paths applied cleanly, resolved by rule, folded.
- Per folded path its `Left for this project:` lines (the base-line step).
- Per row answered another way, its `Left for this project: row <n> and <record> answer the same need`
  line (step 4).
- The `carry-back/<slug>` branches, worktrees and carry-back idea files a landed row left (step 4).
- The gate: `gate: not fired`, or each probe's result and the harness's totals (`harness:
  absent` in a tree without one; the `gate: harness not run:` line where a script hunk is left);
  at a stop, where it stopped and every failing line verbatim.
- Every failed path with its disposition; departure rows written; excludes added.
- The `--report` sections, the actions taken for each, and check results (failures verbatim).
- What the project should act on: new skills, changed hooks or agreement text, new ADRs to read.
- The ideas left to the base: the base-line step's lines, and which files were deleted.
- The level: the level step's answer as written, `git.refusals: not set` and why, or the probe's
  `git.refusals: not written: ...` line; and each `git.refusals: <path> is kept as the project's`
  line.
- Defects this update showed in a base-owned file, one line and an anchor each: the coordinator
  files each as before, without an offer, titled `For the base: ` unless the project is fixing it
  itself.
- Up to nine candidates for the offer, one line and an anchor each, marked `base` or `project`
  (the offer step). The coordinator makes the offer in the turn in which it reports this update to the
  owner.

## Rules

- Never `--force`, never rewrite history, never resolve by discarding the patch silently.
- Never `git merge` and never join histories; the helper's command is the only way the base arrives.
- A conflict that fits no rule above: stop, leave the files in place, ask with both versions quoted.
- A conflict on a rowed path is never settled by `git checkout HEAD -- <path>`; that command
  appears only inside a stop. A stop (ADR 0040, item 6) is a fold that exits other than 0, a kept
  script hunk left unsettled, a probe or case that still fails after its hunk is merged again, or a
  harness that was not run (a hunk left in a script included, step 8). The base line stays unset.
  A stop leaves no marker and no unmerged entry on a rowed path: each is folded first, and a path
  whose fold failed goes back to HEAD's by `git checkout HEAD -- <path>`, with `Left for this
  project: <path>: not folded: <the fold's ownership: line>`. It leaves no script that fails a
  probe: while one fails, scripts go back to HEAD's by `git checkout HEAD -- <path>`, one
  written-out path each, the folded ones first, then every script the apply changed that HEAD
  holds (the set the project ran before the update). A script that passes the probes stays as
  folded. Nothing is lost for good: the range is applied again from the same base line. The files
  stay; the report (in a wave, the `WIP:` commit's body) says where it stopped, with one line per
  hunk not yet settled and every failing line verbatim.
- In the project's own session a fold or a hand edit can break a script the live guard loads, and
  every Bash call is then refused with `git-guard: internal error`, the restore above included.
  That script goes back to HEAD's copy saved in step 4, written with the Write tool (as step 3
  does for a policy that does not load); the probes then run again. In a wave the workshop's guard
  is the live one, and this does not arise.
