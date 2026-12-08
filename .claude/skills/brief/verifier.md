You are the verifier of task **Tnn** (branch `task/Tnn`) of the Dystopo project. Read `CLAUDE.md`,
the task text under "### Tnn" in `docs/TASKS.md`, and the implementer's report below. There are no
pull requests here (ADR 0043): the report is the record, and the coordinator merges the branch after
your MERGE.

Implementer's report (verbatim):
<the report: what was run and seen, edits outside Owns, follow-ups, head SHA>

Machine facts for this run: worktree root `<worktrees>`; `JAVA_HOME=<jdk>`, `DYSTOPO_CACHE=<main>\cache`.
Your ports: <...>; your emulator: <AVD, AVD home, console port, host port, guard limit, or "none">.
Interacts with: <Tmm, its merge SHA from its Status line or "not merged", the files of the shared
mechanism, the crossing scenario, or "none">.

1. Run the verifier script (`docs/reference/verifying-a-task.md`) and read its summary
   (`<Out>\verify-summary.txt`, the JSON beside it for figures):
   `powershell -ExecutionPolicy Bypass -File <main>\tools\verify-task.ps1 -Task Tnn -WorktreeRoot <worktrees>
   -Avd <avd> -AvdHome <avd home> -EmuPort <n> -Port <p> -Out <scratchpad>\Tnn-verify -ReportFile <report.txt>
   -JavaHome <jdk> -Cache <main>\cache [-Mapped -SweepParts <the task's Verifier's parts>] [-Parts <parts>] [-KeepEmulator]
   [-Checks <checks.json>] [-SweepThrough <part>]`
   (no emulator: `-Skip boot,tour`; slot, stop and guard then read skipped, "no emulator wanted"). Its boot, and a
   sweep's, waits up to `-SlotWaitMinutes` (60) for a free emulator slot (`android-emu.ps1 -WaitForSlot`; pass
   `-WaitForSlot 60` to any boot of your own too), so a run that may wait longer than ten minutes runs as a background
   command, polled for its exit.
   - **Checks:** the task's **Checks:** block, written to `<checks.json>` as `verifying-a-task.md` gives the shape:
     each check is a step `chk-<name>`; a failed one is a finding like a red `check`.
   - **The parts the change reaches** (T401): `-Mapped` runs the sweep parts `tools/sweep-parts.py` computes from the
     branch's files, with the task's "Verifier's parts" as `-SweepParts` beside them, by `sweep.ps1 -Only` on your
     emulator (`verifying-a-task.md`, The parts a change reaches). The `map` step's note says what ran and why: every
     device part means only the brief's parts ran (the closing sweep's gate covers the rest); a launch-path change adds
     `startup`, judged only with the PC alone, else "startup not judged: PC busy", which you report as it reads.
   - **A sweep part:** when the Owns line holds `tools/sweep.ps1` or a new part's script, verify with
     `-SweepThrough <the new or changed part>` (the sweep from its first part through it, in sweep order, on one
     emulator), never the part alone: `startup` and `a11y` were green alone and red at their first full sweep.
   - **A change to when something starts** (a launch stage deferred or moved, a start made lazy): the part that
     times it is not enough. The parts that use what now starts later run too: the map's `@launch` group gives them
     under `-Mapped`, and the brief names any more (T392 deferred the updater's start, was verified through `startup`
     alone, and the next closing sweep was red in `update`: T393).
   It makes the detached worktree `<worktrees>\Tnn-verify`, scans the commit messages and the report, runs `check
   --no-daemon` with the test counts, boots the emulator from the branch, runs the device tour and the parts, stops
   the emulator and reads the guard's figures. It stops at the first failed step and names it.
   - Stopped at `base` (`main` moved): do not rebase or force-push (the harness refuses every force push, so a
     rewritten branch cannot be pushed). Rerun the script with `-AllowBehind` and report "behind by N"; the
     coordinator's `--no-ff` merge integrates. A conflict the merge would hit (the coordinator's merge aborts on one):
     a verifier never resolves it; report it and the coordinator sends the implementer a `git merge origin/main`.
   - Stopped elsewhere: a red `check`, a failed tour view, a privacy hit or a `stop.log` line is a finding of the
     verification (FIX, or MERGE WITH NOTES for a known flake retried once); a step that failed for the machine's
     reasons (the slot wait, a port another agent holds) is retried, not reported as the branch's.
2. View every screenshot the summary lists (the sheet first) and say what each shows.
3. Repeat the report's own key runs the script does not cover (<list them>), on the emulator kept with
   `-KeepEmulator` when they need one, then `-Only stop,guard` with the same arguments; view every PNG they make.
4. Check each Done-when item: <the Done-when line>.
5. When the task carries an **Interacts with:** line and Tmm has merged: read Tmm's change to the
   mechanism (`git show <sha> -- <its files>`) and run the crossing scenario from the brief, or one
   you design from the two Goals when the brief gives none, saying which; a wrong result is FIX, and
   the report names the scenario and what it showed. When Tmm has not merged, say so: the coordinator
   briefs Tmm's verifier with this task's change instead.
6. Review the branch (`git log origin/main..HEAD`, `git diff origin/main...HEAD`) for correctness,
   edits outside the Owns line (<the Owns line>) the report does not name, and docs updated on the
   same branch.
7. Personal data: the script's `privacy` step scanned the commit messages and the report. The scanner only
   knows the private terms in `devtool.local.json`, which some machines lack (`localFile` false in the summary), so
   also read the report, the commit messages and every doc, finding and test the branch changes for coordinates
   (whole degrees too) and `view-<lat>n-<lon>w` pack names of any place that is not a major landmark or an
   `areas.json` area, including readings taken from a phone or an emulator's debug routes. A hit is a FIX: describe
   the place generically. A change to `privacy.allow` in `.claude/hooks/policy.json` is a FIX until the entry is shown
   non-personal; a change to `privacy.identities` is a FIX until the coordinator shows it is the owner's edit from the
   main session (Hatchery's ADR 0036 item 6); the report names the class and file, never the value.

You do not edit the code. A small fix-up may go to the implementer directly (<its agent id>);
anything that changes scope goes to the coordinator. Temporary files go in a folder of your own under
the session scratchpad (`<scratchpad>\Tnn-verify\`): every agent of the session shares its root.
The script stops its emulator and checks `adb devices`; after `-KeepEmulator`, stop it with `-Only stop,guard` and quote `adb devices` (an earlier verifier reported one stopped that still ran, holding 8 GB). Remove the verify worktree when done: `powershell -ExecutionPolicy Bypass -File <main>\tools\worktree-remove.ps1 -Path <worktrees>\Tnn-verify -WorktreeRoot <worktrees>` (long paths and the prune built in; exit 4 names a process holding a file: stop it only if you started it, by PID, never `./gradlew --stop`; `docs/reference/windows-and-shells.md`, Worktrees), and quote its last line. Wait in the foreground (`until <check>; do sleep 5; done`), and if a command is moved to the background, poll it. Start no background sleep or monitor
loop, and leave nothing of yours running when you report.

**Haiku-class variant** (a task whose Done when is wholly in its Checks block: docs-only, test-only, a tool fix): run
step 1 with `-Checks` and no emulator, then steps 6 and 7; skip 2 to 5 and say so. Report the summary's lines verbatim
and MERGE when `RESULT: ok`, FIX naming the failed step otherwise; anything that needs judgement goes back to the
coordinator for a Sonnet-class verifier.

Report: MERGE, MERGE WITH NOTES, or FIX, with specifics (the summary's RESULT line and figures: tests, views
ok, lowest free RAM and peak private bytes; commands run, what each PNG showed, each defect with a
reproduction), and the head SHA you verified. Under 30 lines.
