# Dystopo — notes for agents

Open-source, offline-first topographic maps. This file holds the rules; facts, procedures and decisions are one pointer away.
A coordinator session reads `docs/HANDOFF.md` (the map of the handoff streams, ADR 0082) and the stream in `docs/handoff/` it works on, on start, on resume and after a compaction; neither is imported, to keep them out of every other session's context.
**Process base:** shared with Hatchery (https://github.com/jasondorjeshort/hatchery); what Dystopo takes and what differs: ADR 0020; provenance, base line and departures: `docs/design/decisions/0038-adopted-from-hatchery-after-t121.md`. When a rule proves wrong in practice, fix it in the same sitting, say why in the commit message, and carry the fix back to Hatchery.
The base's agreement sections are each replaced by a one-line pointer at this file's own section (imports below; files in `.claude/project/`, kept as imports because `policy.js --claude-check` requires each section imported or replaced).

Branch: main

@.claude/project/this-agreement.md
@.claude/project/where-things-live.md
@.claude/project/delegation.md
@.claude/project/debug-interface.md
@.claude/project/major-decisions.md
@.claude/project/usage-gating.md
@.claude/project/model-routing.md
@.claude/project/one-review.md
@.claude/project/git.md
@.claude/project/licensing.md

## Where things live
- System map and where every topic is documented: `docs/ARCHITECTURE.md` (its last section is the doc index). Read a directory's `README.md` before its files.
- Facts (commands, debug routes, emulators, this machine's paths and ports, Windows quirks): `docs/reference/`. Start with `machines.md` for paths and ports.
- Decisions: ADRs in `docs/design/decisions/`. Design detail, measurements and the dated log: `docs/PLANNING.md` (read it before architectural changes). Tasks: `docs/TASKS.md`.
- Investigation results: `docs/findings/`. Steps only the owner can take, phone tests included: `docs/operator/`. Procedures: skills in `.claude/skills/` (`brief`, `wave`, `sweep`, `release`, `handoff`, `proposal`, `adr`, `finding`). Path-scoped conventions: `.claude/rules/` (docs, Kotlin, the track database, Android, dependencies and sources; the format: `docs/reference/rules-format.md`).
- Hooks: `.claude/hooks/` (usage gate, `git-guard` with the base's push scan, `post-edit`; `node .claude/hooks/test-hooks.js`; policy in `policy.json`, ADR 0035) and the git hooks in `tools/git-hooks`. Updates from the base: the `update-from-hatchery` skill (ADR 0037).

## Layout and commands (detail: `docs/reference/code-layout.md`, `docs/reference/devtool-commands.md`)
- Modules: `shared/` (KMP core; `commonMain` stays pure Kotlin, **no `java.*` imports**; `.claude/rules/kotlin.md`), `devtool/`, `serverlib/` and `server/`, `tilebuild/`, `androidApp/`, `tools/`; `areas.json` holds public named test areas, personal ones go in the gitignored `devtool.local.json`.
- Conventions (`.claude/rules/kotlin.md`): every raster through `MercatorWindow`; elevation `Float` metres in **EGM2008**, `NaN` for no data; commands print one JSON object and write PNGs to `out/` (**view the PNGs**); tests in `shared/src/commonTest` run offline; rendering guarded by goldens and `StyleParityTest`.
- JDK 21 is required (`JAVA_HOME` path in `docs/reference/machines.md`). `./gradlew check` runs all tests, goldens and the licence check (no device needed); every other command, `devtool` working directory and cache: `docs/reference/devtool-commands.md`.

## Android and dependencies (path-scoped rules, loaded when you touch the files)
- `.claude/rules/android.md` (`androidApp/**`, `tools/android[-_]*`, `tools/test_android_*`, the release files): loopback token and debug routes, driving the app, no Wi-Fi gates, units, publishing.
- `.claude/rules/dependencies-and-sources.md` (build files, `gradle/**`, `sources.json`, `serverlib/**`, `devtool/**`, `androidApp/**`, `tools/*.py`): the full text of the three rules kept below.

## Debug before you push
The implementer debugs the change; the reviewer confirms. Before handing the branch over:
1. `./gradlew check` green.
2. Exercise the change end to end with the real tooling: render the affected areas at the zooms that matter and look at the PNGs; `tiles --verify` for tiles; `tools/demo-check.py` for the viewer; `tilebuild` for the profile; the device tour for anything on the phone. Fix what you find, then re-run.
3. The report lists exactly what was run and seen; it becomes the merge commit's body (ADR 0043). A verifier agent repeats the key runs; "the reviewer will catch it" is not a plan.
4. **Documentation is part of done.** Update the docs the change touches on the same branch: command, endpoint and setup lines in `docs/reference/`, `docs/SERVER.md` (server behaviour and config), `docs/PLANNING.md` design section (and an ADR) for a changed design, `tilebuild/PROFILE.md` for layers, `sources.json` for data sources, the KDoc atop a `*Routes.kt` for its routes, `docs/ARCHITECTURE.md` for a new module or format, and this file only for a rule. Measurements and findings go in the report; the coordinator carries them into the dated log, and what outlives the task into `docs/findings/`.

## Working in parallel (several agents at once)
- One task from `docs/TASKS.md` per agent, in its own git worktree on branch `task/<task-id>` (paths per account: `docs/reference/machines.md`). Work only in that worktree and stay inside the files the task's **Owns:** line gives it. Nobody commits to `main` while agents are active except the coordinator's own doc edits.
- Set `DYSTOPO_CACHE` to the main checkout's `cache` so worktrees share downloaded data instead of re-fetching it from USGS and AWS.
- Before pushing: `./gradlew check`, then `git fetch && git rebase origin/main`. Push the branch and report to the coordinator with measurements, timings and what you saw in the PNGs; there are no pull requests here (ADR 0043). Don't commit PNGs (goldens excepted).
- Don't edit the Phase 0 log in `docs/PLANNING.md` from a task branch; the coordinator adds the entry when merging. Edit other docs only where the task says so (and for the docs your change touches, above).
- The privacy hooks run in worktrees too. Use only public areas from `areas.json` in anything committed or written up.
- **Stop only your own processes, by PID or by emulator serial.** Never match processes by name or command-line substring: once that killed every other agent's emulator and the coordinator's live server (finding `docs/findings/2026-10-10-kill-by-command-line-substring.md`). The same goes for `./gradlew --stop`: it stops every Gradle daemon of the account, including a server another agent runs through `:devtool:run` (it killed the coordinator's live server on 2026-10-12); run your own Gradle with `--no-daemon` if you must, and never stop daemons you did not start.
- **Never create a junction or symlink inside a worktree that points at the main checkout**: removing the worktree follows the link and deletes the target (it wiped the main `out/` once). Read shared data by absolute path, copy the few files you need, or generate into your own `out/`.

## Coordinating a wave
The coordinator's rules (own hands, roles, models per kind of work, hub and spoke, wave size and the usage gate, merge only after a verifier's MERGE, reporting from the remote, privacy, handoff, questions to the owner by multiple choice) and procedures are the `wave` skill, section Coordinator rules; load it first (also `sweep`, `release`, `brief`, `handoff`). Outside a wave these still hold:
- **The coordinator's own hands** (ADR 0026): it reads, decides, briefs, writes the board, handoff and log, merges a verified branch and pushes its own doc edits; everything that runs the project (builds, servers, emulators, gradle, pulls, cleanup, every fix) is delegated, even one command. When no agent can be launched, it writes the handoff and stops.
- **Questions to the owner are multiple choice** (owner, 2026-11-22): `AskUserQuestion`, two to four concrete options, the recommended one first; a written `Question:` block still lists its options.
- **Report outcomes from the remote, never from the command**: a push, merge, tag or release is reported only after an independent read shows it (`bash tools/push-verified.sh`, `gh release view`); agents' reports are checked the same way before they are relayed; a command for another repository uses `git -C <path>`.

## Wave size and the usage gate
No new implementers at 75% of the 5-hour meter or at the 7-day hold `policy.json` sets (97 now; a verifier counts as new). Past the line: no new agents, merges go on, a resume by agent id of an agent launched below both holds passes, so write the handoff and stop when nothing can run. Only the owner lifts the line (grant file, `DYSTOPO_GATE_OVERRIDE=1`). The rest, and one-Gradle-agent-at-a-time sizing: the `wave` skill, Coordinator rules.

## Decisions
- A major choice (a format other tools or phones read, a protocol or API, a routing or rendering engine, a build system, a dependency the whole project leans on) goes through a proposal, a critic and an ADR before building (`proposal` and `adr` skills). A decision made in prose gets an ADR.
- Technical decisions are the coordinator's after the critic, reported to the owner. **What humans see and touch** (the front end, flows, wording, visuals): in alpha, a change that an idea or a task entry describes is built without asking and shown in the task report with screenshots and its new strings; the owner adjusts it afterwards (ADR 0031). Data format changes are built the same way in alpha, listed in the report, user data migrated (ADR 0033). A removed flow, the app's identity and new data flows are still flagged, not guessed.
- **No other product names in user-visible text** (owner, 2026-10-13): labels, options, help, errors and `--help` output name no other mapping software; code, KDoc, docs and the log may.
- **Survey before deciding** (owner, 2026-10-23 and 2026-10-25; ADR 0039, ADR 0044): a default, wording, control or flow users see, or a technical choice, that is in doubt and unsettled gets one read-only survey agent first (`brief` skill, `benchmark.md`, which holds the full rule, including the user setting with a researched default when practice splits); never for a choice already made.

## Rules
- **Never commit personal locations.** No home/travel areas, real GPS tracks, or coordinates that reveal where the developer lives or travels, in code, tests, fixtures, docs, planning logs, PR descriptions, or commit messages. That includes indirect hints: nearby place names, lidar project names, DEM cell/tile names. When logging results from a personal area, describe it generically. Use public places (Rainier, Mont Blanc, Glacier/Waterton, Bonneville) or synthetic data in anything committed.
  - Git hooks in `tools/git-hooks` enforce this against `devtool.local.json` (area names, `privateTerms`, bbox coordinates, DEM cell names), and the pre-push hook chains the base's personal-data scan of every outgoing commit (ADR 0037). Enable once per clone: `git config core.hooksPath tools/git-hooks`. They need Java (`JAVA_HOME` or `java` on PATH) and Node.
  - **Never bypass with `--no-verify`** (`git-guard` refuses it). If the check fires, fix the content.
- **Dependencies must be permissively licensed** (MIT, BSD, Apache-2.0, EPL/EDL); no GPL or AGPL; LGPL only in `tilebuild`; don't copy code from other projects (`./gradlew check` enforces; detail `.claude/rules/dependencies-and-sources.md`).
- **A new data source gets a `sources.json` registry entry first**, with licence and attribution.
- **Fair use of free shared sources** (owner, 2026-12-02): keep to the published terms and courteous practice (own User-Agent, few parallel requests, caching, no forbidden bulk fetching); detail in the rule file above.
- **Privacy beyond the hooks:** a place the owner asks about in chat may be a private term even if it is a famous summit; a local pack for a private place gets an alias name (the live server lists `out/` by file name); `out/` and the caches are regenerable, the signing key and `devtool.local.json` are not.
- **The release key never changes and never enters the repo** (`.claude/rules/android.md`).
- **Every feature must be agent-testable:** unit tests in `shared`, plus a devtool command or debug route that triggers it and reports results as JSON or PNG.
- Commit as you go with descriptive messages. Don't amend pushed commits. The coordinator's own doc edits go straight to `main`; everything else goes through a task branch, a verifier and the coordinator's merge (above; no pull requests, ADR 0043).
