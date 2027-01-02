---
name: wave
description: Run a wave of owned tasks as the coordinator - resume a session, launch implementers and verifiers, merge a verified branch (merge sequence, log entry, cleanup), and close the wave; also holds the coordinator's standing rules (own hands, roles, wave size and usage gate, merge and report, privacy, questions). Use when resuming a coordinator session, launching or merging task work, after a verifier reports, or when asked where the wave stands.
---

# Wave

The coordinator's procedures, moved here from `CLAUDE.md` (Coordinating a wave) in T84, and since 2026-12-04 the rules they serve too (the coordinator's own hands, roles and models, hub and spoke, wave
size and the usage gate, reporting from the remote, privacy: section Coordinator rules). What worked across waves 1 to 5 (24
tasks, 24 PRs, one coordinator) and has held since; keep it unless there is a reason to change.
Hatchery's proposal 0003 describes the same workflow for the base, with pull requests; here there are
none since 2026-10-24 (ADR 0043): the coordinator merges a verified branch itself.

## Coordinator rules

Moved here from `CLAUDE.md` (Coordinating a wave; Working in parallel, model per kind of work) on 2026-12-04 to shorten what every session loads; text unchanged. A coordinator session loads this skill first.

- **The coordinator's own hands** (ADR 0026). The coordinator reads, decides, talks to the owner, writes `docs/TASKS.md`, the briefs, the handoff (its stream in `docs/handoff/`, the map `docs/HANDOFF.md`) and the log (`merge-log.py`), merges a verified task branch, commits and pushes its own doc edits to `main` (`push-verified.sh`), and decides and announces a release; nothing else. Everything that runs the project is delegated, even one command: pulls and rebases, installs, any `./gradlew` task, pack builds, servers (8765 included), emulators, sweeps, release builds and draft checks, worktree and branch cleanup, every fix. When no agent can be launched, it writes the handoff and stops.
- **Unit of work is a task, not a folder.** Owns lines partition the files so agents never collide (a feature usually spans `shared`, `devtool` and tests, so a folder-owner would need a handoff for every feature); two tasks that must touch the same file go in different waves, or one owns it and the other records a follow-up.
- **Roles.** Coordinator (most capable model); implementer per task (Opus-class): builds, tests, debugs end to end, pushes its branch and reports; verification per branch in two steps (ADR 0084): a runner (Haiku-class) runs `tools/verify-task.ps1` once, waiting once, and reports the path of `judge-input.md`; a judge (Sonnet-class, a fresh agent) reads it, views the PNGs, reads the diff and returns MERGE / MERGE WITH NOTES / FIX; the single verifier (Sonnet-class) where the coordinator names the fallback; chores (Haiku-class), escalated to Sonnet on a failure or when a sheet must be viewed.
- **Hub and spoke.** Agents report to the coordinator; a verifier may message its implementer for a small fix-up, but scope or ownership changes go through the coordinator. Nobody edits another task's files.
- **The PC's load gate** (T550, the owner's question of 2026-12-19). Before launching an agent that builds or boots, read `tools/pc-load.ps1 -Gate -CostGB <n>` (from a chore or the launch itself; `docs/reference/pc-load.md`) with the lane kind's peak: a verify or implementer `check` 11, an emulator sweep 9, a verify emulator 8, a light `check` (in-process Kotlin, `-Xmx3g`) 5; launch only on `launch`. On the 48 GB PC two heavy lanes stay the ceiling (24 GB free with none, 8.2 GB at two lanes' worst overlap); a third runs only as a light `check` the gate passes. RAM decides there, not CPU or paging.
- **Wave size and the usage gate.** One Gradle-using agent at a time unless the owner says wider (owner, 2026-11-04, ADR 0057: eight at once left the PC 2 GB free); on the 128 GB PC four at once from wave 49, timed runs alone (owner, 2026-11-25, ADR 0070), with four emulators again from 2026-12-04, about 80 GB (the owner, the memory guard in place; two from 2026-12-02 after the PC ran out of memory; four from 2026-11-30; ADR 0070 amended), sized by the whole-cost rule of the `wave` skill (Plan and launch, step 4; ADR 0048). Stop launching new implementers at 75% of the 5-hour budget (owner, 2026-11-25; 50% before) or at the 7-day hold `policy.json` sets (75 by default, owner 2026-10-17; 97 while this project is the owner's priority, commit 576fd444 (100 from 05456a6 before it); this session's file under `~/.claude/usage-state/`, written by `.claude/statusline.js`; the `usage-gate` hook enforces it, numbers in `.claude/hooks/policy.json`); past the line, merges go on and a fix round may resume an agent that was launched below it (by its id; T376, ADR 0035's amendment), while a new agent, a verifier included, waits for the reset or a grant (owner, 2026-11-26: "Resumes pass, new agents wait"; before that verifiers too, 2026-10-10, which the gate never allowed). Only the owner lifts the line: a grant file in `~/.claude/usage-gate-overrides/` (one meter or both, until a time, for a session, a project or the user; ADR 0035), or a session started with `DYSTOPO_GATE_OVERRIDE=1`. Say the reading when crossing it.
  At HOLD the gate also refuses a `SendMessage` that resumes or messages an agent, except a report to `main` and a resume, addressed by the agent's id, of an agent this session launched with both readings under their holds (T376, ADR 0035's amendment); the deny line refuses every resume (it names none that passes); the numbers are in `.claude/hooks/policy.json`.
- **Merge only after a verifier's MERGE**, by the `wave` skill's merge sequence: a `--no-ff` merge into `main` whose body is the scanned report, pushed with `push-verified.sh` (ADR 0043); delete a task branch only after `origin/main` contains it (`git branch -d`, never `-D` for a merged task). **Publish after a green post-wave sweep** without asking again (ADR 0024).
- **Report outcomes from the remote, never from the command.** A push, merge, tag or release is reported only after an independent read shows it (`bash tools/push-verified.sh`, `gh release view`, the artifact downloaded from the draft); agents' reports are checked the same way before they are relayed. A command meant for another repository uses `git -C <path>` and prints `git rev-parse --show-toplevel` first (finding `docs/findings/2026-10-11-reported-push-that-never-happened.md`).
- **Privacy at the coordinator too.** Log entries and task reports describe personal areas generically; the hooks catch names and coordinates, not paraphrases, so a report goes through `PrivacyCheck` before it becomes the merge commit's body, and the push scan reads it again (`wave` skill). A place the owner asks about in chat may be a private term even if it is a famous summit; use only `areas.json` names in anything written down. A local pack for a private place gets an alias name (the owner's demo pack is `sdc`): the live server lists `out/` by file name. `out/` and the caches are regenerable; the signing key and `devtool.local.json` are not.
- **Handoff.** Rewrite its handoff stream (`handoff` skill) at the end of every coordinator session and before any stop, so a fresh session resumes from it alone.
- **Brainstorm after a triage or a wave** (owner, 2026-11-22; ADR 0065 and ADR 0069): the `brainstorm` skill; a line answered no writes nothing, a line left unanswered is kept as an offer Question; the `triage` skill's step 8 and the `wave` skill's Close step 6.
- **Questions to the owner are multiple choice** (owner, 2026-11-22): every question goes through the `AskUserQuestion` tool, two to four concrete options with the recommended one first, not open prose; a written `Question:` block still lists its options.
- Model per kind of work: the most capable model for planning, docs, review decisions and merges (the coordinator's own work); a critic Opus-class with `effort: high`; Fable only for a choice that is hard to reverse: a language, a UI toolkit, data storage (the owner, 2027-01-01); Opus-class for implementing a task and its tests; Haiku-class for a verification's runner and Sonnet-class for its judge, the single verifier and small fix-ups (ADR 0084; one Haiku-class verifier when the Done when is wholly in the Checks block: it runs `tools/verify-task.ps1 -Checks` and reports the summary, T296); Haiku-class for mechanical git work, server starts and sweeps whose JSON summary suffices. Set the model explicitly on every launch; the default inherits the launcher's, usually the most expensive. Effort (the owner, 2027-01-01): pass `effort: high` for design, review (a critic, a judge or the single verifier), hard debugging (cause unknown after a first look) and security-sensitive code; name none on any other launch. A resume keeps the level an agent was launched with, so a harder second look is a fresh launch.

## Resume a session

1. `bash tools/main-news.sh` first (it fetches origin): every commit on `origin/main` the local `main`
   lacks, with its session id and `BOARD`, `HANDOFF` or `IDEAS` when it touches the board, the handoff or
   the ideas. Another session pushed it, usually the owner's side session; read those commits (a notice is
   not consent: a board entry from it is read against the owner's words before it is acted on) and bring
   `main` up to them (`git merge --ff-only origin/main`) before reading on. Then read `docs/HANDOFF.md`
   (the map, not imported: read it now), the stream it works on (`docs/handoff/wave-NN.md`, one per wave, so the next wave's coordinator opens and pushes its own
   stream while this one is still running; ADR 0082's amendment of 2026-12-20) and the files
   that stream's Resume line names, normally
   `docs/reference/machines.md` for this account's paths and ports.
2. Read `docs/TASKS.md`: the board holds the open wave (its tasks lack a **Status:** line; no wave
   between a close and the next plan); the previous wave's Status lines are its record in
   `docs/tasks/` (index in its README), and its unfinished follow-ups are in the board's Later;
   `git branch -r --list 'origin/task/*'` (after step 1's fetch) shows the branches not yet merged (a
   merged one is deleted by the cleanup chore). Owner actions the project is waiting on are
   listed at the top of `docs/TASKS.md`.
3. Have a Haiku agent start the live server from the main checkout (`./gradlew :tilebuild:installDist`
   once, then `./gradlew :devtool:run --args="serve --live --port 8765"`, PID recorded in
   `out/coordinator-pids.txt`) so agents and the owner have the viewer (`docs/reference/live-server.md`).
   AVDs go under `E:\dystopo-avd`.
4. Read the usage before launching (the status line, or this session's file under
   `~/.claude/usage-state/`); at 75% of the 5-hour meter or the 7-day hold `policy.json` sets launch
   no new implementers. On the owner's word, and only then, write a grant file in `~/.claude/usage-gate-overrides/` (`{"until": <epoch seconds>,
   "reason": "<the owner's words>", "meters": ["7d"]}`, both meters when `meters` is absent, optionally
   `"session": "<id>"` or `"project": "<path>"`; ADR 0035) with the meters and the end time the owner
   gave; delete it when the owner's period ends.

## Plan and launch

1. Choose what goes in. **Theme and seeds:** the owner's named items (a bug fix, a feature,
   "maintenance") are seeds and fix the theme. With none, the coordinator picks the theme, after one
   read-only researcher (Sonnet-class) has proposed two or three themes with a candidate list each
   when the choice is not plain; a technical decision, reported, not asked. **Candidates:** what fits
   the theme (keywords, `related:`, files shared with the seeds) among the ideas with a `Plan:` or an
   answered Question (not a `Waits:`, an offer Question or a file with a `New:` line;
   `docs/ideas/README.md`; `node .claude/hooks/queue-list.js ideas` lists the blocks), the board's
   Later and the open findings; one line each: value, readiness, rough cost. **Fill to size:** seeds
   first, then the best-ranked candidates until the wave reaches what step 4 (ADR 0048) and the
   usage gate allow; a candidate sharing files or a mechanism with a seed is favoured only when the
   Owns lines stay disjoint. A wave is sized at 15 points or more in the allowance's units (the owner,
   2026-12-13: "Sizing waves to 15+ points is good"); there is no upper size to keep under, so a wave
   grows past that when its seeds need it or a candidate fits the theme ("we don't have a problem
   with waves being too big, really"), bounded only by step 4 and the usage gate. **Off-theme work
   rides along:** bug fixes and the owner's requested changes go into the next wave that has room,
   whatever its theme; the theme ranks the other candidates and never keeps those out (the owner,
   2026-12-14: "although waves may have a theme, fitting bug fixes and my requested changes in can
   ignore/go alongside that theme"). **Record:** the wave paragraph names the theme and why, the seeds, and
   the two or three strongest candidates left out, with one reason each.
2. Write the wave in `docs/TASKS.md`, under the number of the alpha it will ship as: one wave, one alpha (the owner,
   2026-12-29: "We need to keep those in sync"). A second alpha needed inside a wave closes it at the first, and what is
   left becomes the next wave (wave 61 split so). Per task a Goal, an **Owns:** line, a **Done when:** line
   and, where two tasks share a mechanism behind disjoint Owns lines (a hook, a cache, a format, an
   index, a join), an **Interacts with:** line on each naming the other task and the mechanism
   (ADR 0048), and a **Checks:** block after Done when for the items a script can judge (a JSON path and
   its value, an exit code, a test count; the shape in `docs/reference/verifying-a-task.md`, A Checks file),
   written as the JSON the verifier passes to `tools/verify-task.ps1 -Checks`, or "none". A task that adds a screen, a Settings row or a card line names in its Done when the
   sweep step that opens it, new or existing (`tools/android-ui.py` `features`, the a11y screens):
   wave 33's row, help and card line were in no sheet, and the sweep's `-First` matched nothing
   without saying so. `python -I tools/sweep-diff.py --check-first <names> [--sweep <folder>]` says
   which part and step save each name's frame and exits 1 when the sweep runs none (T319); a frame a
   task adds exists only on its branch, so it is run on the existing steps a Done when names at
   planning, by the implementer on the task's own frames on its branch before hand-over, and by the
   coordinator on the `-First` list before a sweep. Make the Owns lines disjoint; two tasks that must touch one file go in different
   waves, or one task owns the file and the other records a follow-up. A file several tasks append to in
   one wave (a settings registry, a dispatch block, a speech file) takes each task's block at the end
   under a comment naming the task, closed by the task's own sentinel line (`// end Tnn`) after its
   closers, so a rebase keeps both blocks (finding 2026-10-31; held in two rebase rounds of wave 24);
   every worktree sets `merge.conflictStyle diff3`. A wave paragraph at the top
   states ownership
   resolved for the wave and the machine's paths when they differ from `docs/reference/machines.md`.
   Before the critic, list the wave's open choices (user-facing or technical) that nothing settles
   and launch one read-only research agent per choice (`brief` skill, `benchmark.md`; ADR 0039 and
   ADR 0044, owner's standing order of 2026-10-25); write each answer into its task, with the
   behaviours that become user settings and their defaults.
3. Run the written plan past a critic before launching anything (Opus-class with `effort: high`, read-only;
   owner, 2026-10-16: standard for every wave). Its brief names the wave section, the previous wave's
   record (`docs/tasks/wave-NN.md`, its Status lines) and the board's Later, the candidate list of
   step 1, the ideas and ADRs the plan draws on, and asks for numbered objections with severity and
   evidence on: whether the selection is the best set for the theme and which left-out candidate is
   stronger than a chosen one, any task that commits the project to a direction it should not take, disjoint Owns lines over files that exist, task size, every Done-when a command or
   observable, a sweep step named for every new screen, row or card line, premises checked against the code, major choices that need a proposal, follow-ups
   dropped silently, cross-task sequencing, behaviour shared across tasks that no Interacts with
   line names, choices left to an implementer's taste without research,
and settings added or missing against ADR 0044. Answer every objection by editing the plan or by writing
   why not in the wave paragraph; launch after the edits, re-plan on a blocking one.
4. Size the wave by its whole cost, not by whether its launch fits (ADR 0048): per task an
   implementer, a verification (a runner and a judge since ADR 0084, whose target is under 0.5M fresh tokens
   a task; measured with `tools/agent-cost.py`: T475 0.10M, T476 0.23M with two reruns, against T472's 2.1M and
   T443d's 2.5M), one fix round with its re-verify and the merge, plus the wave's fixed cost
   of research agents, the critic, the post-wave sweep and the release. Figures: 2.0 points of the
   7-day meter per task, 2 per wave and 0.5 per release (revised 2027-01-01 from wave 62's close: 17 tasks with device
   work took 50.8M fresh tokens, 3.0M a task, and the shared meter went from 55 to 90 against about 20 figured; before
   that 1.0, kept 2026-12-19 at wave 58's close: 33 tasks' agents took 34.0M
   fresh tokens, 1.03M a task, and the meter read about 44 (65 to 98 before the reset of 2026-12-17, then 0 to 11)
   against about 39 figured with a second whole closing sweep, inside five points; the first close where this project
   was the meter's main consumer, the base's sessions nearly all the rest (the owner, 2026-12-19), so the best-grounded
   reading yet: about 1 point per 1M fresh tokens;
   kept 2026-12-13 at wave 57's close: the agents took about 8.0M
   fresh tokens over 19 tasks, 0.42M a task, a third of waves 51 to 53, but the meter read 0 to 63 against about 20
   figured, shared with a peer planning session, and the implementers' cache reads run 18M to 37M a task, so the
   fresh-token sum understates the meter; revised 2026-12-03 from the close of waves 51 to 53: the agents took
   50.2M fresh tokens over 40 tasks, 1.26M a task against wave 49's 2.1M; the meter ran across a reset and three waves at once, so
   the token sums rule; before that 1.75, revised 2026-11-28 from wave 49's close: 38 points read for
   twenty tasks, a critic, three full closing sweeps and a release on a meter the phone session shared, against 32.5
   figured; the tasks' agents took 42.8M fresh tokens, 2.1M a task, one of them 10.2M; before that 1.5, revised
   2026-11-26 from wave 48's close: 52 points read for twenty
   tasks, a critic, a sweep and a release on a meter three sessions shared, against 21.5 figured; the tasks' agents took 29.6M
   fresh tokens, 1.5M a task, four of them over 4M with a fix or cost round, and a coordinator's session two days long is a cost of
   its own; before that 1.0, 1 and 0.5, revised 2026-11-21 from wave 43's close: 2 points for four
   tasks, a critic, a sweep and a release against 7.5 figured, about 2.5M fresh tokens; wave 41 about 4.5M for four points;
   before that 1.5, 1.5 and 1, revised 2026-11-19 from wave 38's close: about 2 points for
   one task with a fix round, two surveys, a critic, a sweep and a release, against 8.5 figured; T307 1.6M fresh tokens over five
   agents; wave 37 read 2 for two tasks; one close is a thin basis, so halved, not cut to the reading; before that 3.0, 3 and 2.5,
   revised 2026-11-17 from wave 35's close: 38 points for
   eleven tasks, two critics, a sweep, an A/B run and one release, against about 16 figured at 1.0, on a meter shared with the
   owner's other work; agent-cost.py's per-task token sums are the better guide from now on; before that 1.0, revised 2026-11-14 from the close of wave 32's second half: 16 points
   for eleven tasks, two releases, three full sweeps and a critic on a meter that began the half at 1, against 35.5 figured at
   2.5 a task; 1.0 puts that close and wave 28's inside the five-point band, and wave 30's 45 stays the one reading it does not
   explain; before that 2.5, revised 2026-11-08 from wave 30's close: 45 points for
   eleven tasks, three releases, two critics and a day of idea and triage work, against 15.5 figured at 1.25 a
   task, so the serial model's implementer-plus-verifier pairs cost about twice wave 28's; before that 1.25,
   revised 2026-11-05 from wave 28's close, 11 points for 10 tasks; before that
   1.5, revised 2026-11-02 from the closes of waves 22, 23 and 26, which
   read 24, 25 and about 5 points for 18, 14 and 6 tasks against the starting 3 and 5 read off waves 20
   and 21; the ADR 0048 scan outcome and finding
   `docs/findings/2026-11-02-wave-cost-figure-overstated-three-closes.md`); revised at each close from the
   readings the allowance sentences collect, in the commit that writes the close's reading. Launch only when the
   meter at planning plus that cost is at or under the 7-day hold `policy.json` sets, and otherwise
   plan a smaller wave or wait for the reset (the 5-hour meter keeps its own line, Resume step 4).
   Write the allowance into the wave paragraph as one sentence: the meter at planning, the task
   count, the cost assumed, the figure it adds up to. One Gradle-using agent at a time unless the owner says wider (ADR 0057; four on the 128 GB PC from wave 49, the emulators queued at four, ADR 0070), so a wave
   states its order; agents with no Gradle or emulator may run alongside; a wave
   larger than the budget is not launched in halves on the same meter.
5. Brief each implementer with the `brief` skill (`implementer.md`), its own worktree, ports and
   emulator; set the model explicitly (Opus-class).
6. A task that faces a major choice writes a proposal first (`proposal` skill).

## Verify

1. As each implementer reports, verify in two steps (ADR 0084; `brief` skill, `verifier.md`): first
   launch a **runner** (Haiku-class) whose brief carries machine facts only and the paths of the files you
   wrote for it (the report as text, the Checks file, a scenario script); it starts `tools/verify-task.ps1`
   in the background as its first call, waits once on the exit notice (no polling, no sleep: a subagent's
   prompt cache lasts 5 minutes, and each wake after a long wait writes its whole context again), fixes
   nothing and reports the path of `judge-input.md`, which the script writes. Then launch a **judge**
   (Sonnet-class, a fresh agent) with the report, the runner's report and the Done when: it reads
   `judge-input.md`, views the PNGs, reads the diff, judges the Interacts-with crossing and privacy, and
   returns MERGE, MERGE WITH NOTES or FIX with specifics. The runner's options, by task
   (`docs/reference/verifying-a-task.md`): a task whose Owns line holds `tools/sweep.ps1` or a new part's
   script, `-SweepThrough <part>`, never the part alone (T296: the order comes from `sweep.ps1 -ListParts`);
   any other task with an emulator, the steps its Done when names and nothing wider (ADR 0088: `verifier.md`, The
   task's own steps; each new step with its neighbour; no named step, script or screen means the Done when is
   completed first); a second run with `-Skip check` adds `startup` when `python -I tools/sweep-parts.py --branch
   origin/task/Tnn` answers `launchPath` (judged only when the PC is alone, so hold launches for it or accept
   "startup not judged: PC busy", ADR 0070) and `upgrade` for a stored format or the upgrade path;
   the Checks block as `-Checks`; a scripted scenario as `-Scenario <file>`. A crossing an Interacts-with line
   names is a step of that task's own `features` part or a scenario script, so the run records it (ADR 0048
   under ADR 0084).
   **The fallback:** a task whose Done when needs a live scenario no script records (a look at a screen
   mid-run, a restart watched) gets the single verifier (Sonnet-class, `verifier.md`); name it in the wave
   paragraph or the brief. A judge never looks at a kept emulator: the runner's is stopped when the runner
   ends (`.claude/hooks/emulator-stop.js`). A task whose Done when is wholly in its Checks block (docs-only,
   test-only, a tool fix) keeps one Haiku-class verifier (`verifier.md`, its variant): one wait, the summary,
   the review.
2. FIX goes back to the implementer (the judge may message it directly for a small fix-up; scope
   changes go through the coordinator); the delta is a runner rerun on the new head plus a small judge
   (the FIX, the delta's diff, the new `judge-input.md`).
3. Read the report, not the diff. Spot-check the delta after a fix round. A judge that missed a defect
   the single verifier would have found sends the wave back to the single verifier (ADR 0084): record it
   in the merge entry and the handoff.

## Merge sequence (coordinator, main checkout; no pull requests, ADR 0043)

1. Read the verifier report.
2. Write the merge message to a file in the scratchpad: subject `Tnn: <title>`, a blank line, then the
   implementer's report (what was run and seen, edits outside Owns, follow-ups; public places only).
   Scan it: `java tools/PrivacyCheck.java scan < <file>`. A hit means rewrite the text first: it
   becomes a commit on `main`, and pushed history is public.
3. `bash tools/main-news.sh` (it fetches origin and lists what another session pushed to `main`; any line
   means reading those commits and `git merge --ff-only origin/main` first, or step 4's push stops with
   exit 3), then `git merge --no-ff origin/task/Tnn -F <file>`: a true merge, so the branch
   stays reachable from `main` and the implementer's commits keep their trailers. A conflict means
   `git merge --abort` and a verifier round that rebases the branch; the coordinator resolves nothing.
4. `bash tools/push-verified.sh`; report the VERIFIED line and nothing earlier. Only then have a Haiku
   agent clean up (`brief` skill, `chore.md`): `git branch -r --merged origin/main` must list
   `origin/task/Tnn`; then `git push origin --delete task/Tnn`, the worktree removal,
   `git branch -d task/Tnn` and the task's AVD and its verifier's (`avdmanager delete avd -n
   dystopo35-Tnn`, after `adb devices` shows neither running; waves 22 and 23 left 27 AVDs, about
   127 GB, and C: reached under 1 GB free during the sweep of 2026-10-31; never `-D` for a merged task. `-d` measures against the branch's upstream or else the checkout's HEAD, so in a main checkout that sits on another branch it refuses a merged task (wave 50): after `git merge-base --is-ancestor <its head> origin/main` exits 0, the brief runs `git branch --set-upstream-to=origin/main task/Tnn` and then `-d`. When a verifier rebased the branch, the implementer's local ref still holds the old commits and `-d` refuses (T227): the coordinator compares patch-ids (`git log -p --reverse origin/main..task/Tnn | git patch-id --stable` against the merged commits), and the brief then runs `git branch -f task/Tnn <merged head>` and `-d`; the worktree removal is
   `tools\worktree-remove.ps1 -Path <worktrees>\Tnn -WorktreeRoot <worktrees>` (long paths, the unlock and
   the prune built in; exit 4 names a process that holds a file; `docs/reference/windows-and-shells.md`,
   Worktrees); launch the chore only after the verifier has reported its last check, or its emulator and
   Gradle daemon hold files in the folder).
5. Write the dated log entry and the **Status:** line to two files and run
   `python -I tools/merge-log.py Tnn <entry> <status>` (it updates `docs/PLANNING.md`, `docs/TASKS.md`
   and `CHANGELOG.md` together, or none of them when it refuses a task already logged or with a Status line;
   T154: the board's last task works whether or not the file ends in a blank line, `tools/test_merge_log.py`); the entry starts `**YYYY-MM-DD: Tnn merged: <title>.**` (the bold date is what the changelog step keys on: wave 22's entries began with a dash and the tool silently wrote no changelog line, fixed by hand at the close) and carries the report's
   measurements and findings, describing any personal area generically. Commit to `main` and push with
   `bash tools/push-verified.sh`; report the VERIFIED line.
6. When the merged change needs the owner's test on a real phone (a crash fix no emulator reproduces, a flow only
   a person can judge), write its entry in `docs/operator/` (its README, Test on the phone: the opening bold line, then
   `Do:`, `Expect:` and `Release:` the coming alpha; T549), in step 5's commit or one of its own pushed the same way.
   The release notes' `to-test` block reads it (`release` skill, step 4); it stays until the owner reports.
7. Rewrite the handoff when Now or Next changed (`handoff` skill).

## Two waves at once

The owner, 2026-12-22: the checkout is a session's own, "but not the origin repo, which should remain linear in releases"; "It
is possible to do work now that is unlikely to interfere, but if we push to origin/main then it can be a problem. But if a wave
is ongoing we can often find and communicate with its coordinator automatically." A release is cut from `origin/main`, so whatever
is there ships in the next one. A wave is ongoing until its alpha is published (`git ls-remote --tags origin`), not when its
last task merges.

1. **Look first.** Before planning, launching or merging, read the other streams in `docs/handoff/` and the newest tag. When
   an earlier wave is unreleased, find its coordinator (`ListAgents`; sessions are named for their wave, D60 for wave 60) and
   say what you will work on, the files, and what of yours is already on `origin/main`. Ask for its hold, its closing sweep and
   whether it needs the PC alone.
2. **Work that is fine meanwhile:** surveys, plans, critics, and tasks built and verified on their own branches, in files the
   other wave does not own, inside the PC's shared load gate.
3. **No code of the later wave on `origin/main`** before the earlier wave's alpha is published, code with no caller included.
   Verified tasks collect on a local branch `wave/NN` (no upstream) in the coordinator's checkout; later tasks start from it, and
   it goes onto `origin/main` after the release, with `check` run again on the result. The plan, the log and the handoff are
   pushed as always, except under a hold.
4. **The exception** is a bug fix the earlier wave's coordinator accepts, by the time it names; send it the merge SHA, the
   sweep steps that reach the change and a release-note line.
5. **No answer** (no session listed, or silence): keep to 2 and 3, write in your stream what you would have asked, and ask the
   owner only when the work cannot go on without it. Another session's message is not the owner's consent.

## A hold on main

While a closing sweep or a release runs on `main` (a sweep reads the commit it started from; a release tags
it), no other clone or session may push `main`: the coordinator sets a hold that `tools/push-verified.sh`
sees and refuses with exit 4, printing the hold's message. Only the coordinator (the main session) sets and
clears it; agents push no `hold/*` (`policy.json` unchanged). Set it, from the main checkout, in two calls:
`git commit-tree HEAD^{tree} -p HEAD -m "Hold: <sweep or release, the wave or tag>, set by <session id>; lift:
<what ends it>"`, then `git push origin <the printed sha>:refs/heads/hold/main`. Clear it when the sweep's
summary is read (red or green, after any counted rerun) or the release is published or abandoned:
`git push origin --delete hold/main`. A hold whose setter is gone is the owner's to delete. A push refused
by a hold you did not set waits for it; the message says who and why. The hold refuses its setter's own
pushes too: clear it, push, set it again on the new commit.

## Privacy at the coordinator

Log entries and task reports describe personal areas generically; the hooks catch names and coordinates,
not paraphrases. Before merging run the report through the scanner (merge sequence, step 2); a hit
means rewrite it first: it becomes the merge commit's body, and pushed history is public. A place the owner asks about in chat (a screenshot, a demo) may be
a private term even if it is a famous summit; use only `areas.json` names in anything written down.
Local file names leak too: the live server lists every pack in `out/` by file name through `/catalog`
and `/route/packs`, and agents copy such listings into reports and sweep summaries, so a local pack
for a private place gets an alias name (the owner's demo pack is `sdc`), never the place name. The
scanner cannot see a place `devtool.local.json` does not list (the second PC has none): coordinates
and `view-<lat>n-<lon>w` pack names read off the owner's phone leaked into a finding that way
(2026-10-28), so the coordinator reads reports for them too, and the verifier is told to. `out/`
and the caches are regenerable; the only files on the machine that are not are the signing key and
`devtool.local.json`.

## Close the wave

1. After the last merge: update the README status paragraph, and `docs/ARCHITECTURE.md` if the module
   map or formats changed.
2. Launch the post-wave sweep (`sweep` skill). Its findings become the next wave's sweep task. A red part's suspects
   come from the map, and the closing log entry gives the reds traced to the wave's own tasks and the hours to place
   each (ADR 0088; the `sweep` skill, Suspects of a red part).
3. When the sweep is green, publish an alpha (`release` skill); the owner need not be asked again
   (ADR 0024). **The gate after a fix** (ADR 0024's amendment of 2026-11-29): when a red closing sweep is answered by a
   fix, the sweep counts as green once a counted rerun on the new `main` is green for
   `python -I tools/sweep-parts.py --range <main before the fix>..<main after it> --red <the red parts> --rerun-of <the red sweep's folder>`
   (its `gate.parts`: the fix's answer, every red part and `check`; `gate.command` is the rerun); `wholeSweep` true (the
   set is every device part), a third fix, or a file the map cannot narrow means a whole sweep again. The log entry
   names both folders and any set ruled by hand. Once the summary is read, the coordinator writes `tools/startup-judged.json`
   (T454; the sweep only reads it): `lastClose` is this wave, and `judged.<label>` too when `startup` ran against a budget
   and was read (the label from `summary.json` `startupBudget`, `default` for none); a skipped `startup` leaves `judged` as it was.
4. Rewrite the handoff (`handoff` skill) and commit it: carry the closed wave's standing lines (machine rules, the
   meter, Later, For the owner, Open findings) into the next wave's stream, opening it if no one has, and `git rm`
   the closed wave's stream in the close's last commit. Read each task's cost with
   `python -I tools/agent-cost.py <Tnn>` (`docs/reference/agent-cost.md`; agent descriptions must name
   the task id) and put its line in the wave record, and the fresh tokens of all the wave's agents in
   the allowance sentence beside the meter reading; revise the per-task figure from the token sums,
   not from the difference of readings, which other work on the account also moves (T298). Add the
   meter at the close to the wave paragraph's allowance sentence; when it is more than five points off the figure in either direction,
   revise the per-task figure in step 4 of Plan and launch in the same commit and say so in the handoff
   (finding 2026-11-02: three closes went unrevised while this said "over" and named no owner step).
5. A Haiku chore moves the closed wave to `docs/tasks/wave-NN.md` by the recipe in that README and
   adds its index line (`brief` skill, `chore.md`; the chore works in the main checkout and commits
   nothing). The recipe first lifts the wave's follow-ups from its Status lines into the board's
   `## Later`, one line per task naming it; read that list, strike what is done or taken, then
   commit the board, the record and the index together and push with `bash tools/push-verified.sh`.
   A failed check in the recipe stops the chore; relaunch it Sonnet-class.
6. Offer the brainstorm (`brainstorm` skill; ADR 0065 as ADR 0069 amends it): after the release,
   and after a push of triaged ideas; one prompted offer per session, its answers by multiple
   choice, its record line as the skill gives it. A release also prompts the rest review (the
   skill's step 7: the `rest` rows of the listing, at most once in seven days; the owner decides
   each line: keep, wake or delete). It is an offered list, not a sitting an agent runs. The first
   review also lists every `Waits:` with no trigger and every one written on a blanket leave
   (ADR 0065, Context), for the owner to restate or convert.
7. Update from the base (owner, 2026-11-25). First look for an update the base's workshop has already
   prepared: a `hatchery-update` branch or worktree in any clone of this project on the PC, or ask a running
   workshop session. When one exists, verify that branch instead of starting a second update, and merge it
   with `--no-ff` (the workshop may have cut it from an older `main`). Otherwise a Haiku chore runs `git fetch hatchery` and reports
   `git log --oneline <base line>..hatchery/main` (the base line is the `Hatchery base:` line of
   ADR 0038). When that lists commits, an Opus-class implementer runs the `update-from-hatchery` skill on
   a branch `task/hatchery-<sha7>` in its own worktree, with `node .claude/hooks/test-hooks.js` as
   its check, and a verifier repeats the check before the merge sequence. A base change wanted
   sooner is taken the same way, by the whole update: never by copying one base commit, which
   leaves the base line behind and makes the next update conflict on text both sides already hold.
