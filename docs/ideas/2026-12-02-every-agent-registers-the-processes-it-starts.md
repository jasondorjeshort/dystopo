---
date: 2026-12-02
kind: chore
related: []
---

# Every agent registers the processes it starts, and the stop hook ends them

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for after a release; offered and accepted by the owner; not sanity-checked.

Only emulators carry a lock file today (`tools/android-emu.ps1`, `emulators.lockDir`), and `.claude/hooks/emulator-stop.js` stops an ending agent's emulators. Gradle builds, servers (`serve --live`, the sweep's own), adb daemons and Python tools are not registered, so when the PC ran out of memory on 2026-12-02 nothing could say whose processes held it. Wanted: the same lock folder takes a line per started process (PID, owner task, kind, checkout); the stop hook ends an ending agent's processes by PID (never by name, CLAUDE.md); one command prints the machine's private bytes and commit by owner. Outranks "A ledger of the app state each sweep part leaves behind": the reboot cost more.

Question: build this, and in which shape? (a) a read-only report first: one script (`tools/process-report.ps1`) that
prints the machine's private bytes and commit charge grouped by process tree under each registered claim and by checkout
(Gradle daemons, servers, adb, Python, the emulators `tools/android-emu.ps1` already locks), changing no hook and
registering nothing (recommended: it answers the "whose processes held it" question of 2026-12-02 in one pass, with no
new rule that could kill another agent's process); (b) the full registry: lock lines per started process, and
`.claude/hooks/emulator-stop.js` (base-owned, a departure row and a carry-back) ending an agent's registered PIDs, which
needs a proposal first because every agent must register or the registry lies; (c) not now, left at rest.

Answer: as recommended: the read-only report script tools/process-report.ps1 (the owner, 2026-12-11).
