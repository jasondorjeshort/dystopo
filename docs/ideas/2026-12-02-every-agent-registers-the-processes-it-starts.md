---
date: 2026-12-02
kind: chore
related: []
---

# Every agent registers the processes it starts, and the stop hook ends them

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for after a release; offered and accepted by the owner; not sanity-checked.

Only emulators carry a lock file today (`tools/android-emu.ps1`, `emulators.lockDir`), and `.claude/hooks/emulator-stop.js` stops an ending agent's emulators. Gradle builds, servers (`serve --live`, the sweep's own), adb daemons and Python tools are not registered, so when the PC ran out of memory on 2026-12-02 nothing could say whose processes held it. Wanted: the same lock folder takes a line per started process (PID, owner task, kind, checkout); the stop hook ends an ending agent's processes by PID (never by name, CLAUDE.md); one command prints the machine's private bytes and commit by owner. Outranks "A ledger of the app state each sweep part leaves behind": the reboot cost more.

Plan: one Sonnet-class pass (the owner, 2026-12-11, as recommended): `tools/process-report.ps1`, read-only, printing the
machine's private bytes and commit charge grouped by process tree under each registered claim and by checkout (Gradle
daemons, servers, adb, Python, the emulators `tools/android-emu.ps1` locks), with the owner each emulator's lock file
names (`~/.dystopo/emulators/<serial>.json`). It changes no hook, registers and stops nothing. The same pass adds one
sentence to the `brief` skill's `chore.md` beside "Stop only processes you started": before stopping an emulator, read
the owner in its lock file and stop only one your own task started (on 2026-12-19 a cleanup chore told to stop
`emulator-5676` found it owned by another session's work, and only its own caution held it off). A line for the script in
`docs/reference/devtool-commands.md` or the tools README.
