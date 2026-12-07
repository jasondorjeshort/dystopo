---
date: 2026-12-05
kind: chore
---

# A JVM harness kills and restarts the cell ledger's writer at every record boundary

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm during wave 55's planning; offered and accepted by the owner; not sanity-checked.

T443b's ledger (`no_backup/tiles.cells`, an append-only journal of framed records over T443's codec in
`shared/.../areas/CellLedgerFormat.kt`) is proven against interruptions on an emulator, three kinds, one moment each.
A harness on the JVM drives the writer and the tile store's index through a scripted download and stops the process
image (the writer's state dropped, the file left as written) after every record and at every byte inside the last
record, then restarts and checks that resume is wanted minus present with nothing refetched beyond the cell in flight
and that the ledger follows the index by T443b's rule. It runs in `./gradlew check`, needs no emulator and covers every
boundary instead of one; it complements, not replaces, the sweep's power-cut idea. Anchor: `app/online/TileCache.kt`
and the ledger once built.

Plan: one implementer (Opus-class). The ledger is built: `CellLedger` in `androidApp/src/main/kotlin/.../app/online/`
(an op queue with a writer, `append`, `flush`, `load` with a `Scan`, `indexChanged`), beside `CellLedgerTest.kt`, which
already has a torn tail and one kill between two writes. Add `CellLedgerCrashTest.kt` there (JVM, no emulator, in
`./gradlew check`): a scripted download of K cells (appends and index changes through the same calls the tile store
makes), run once to a reference file; then for every record boundary and every byte inside the last record, copy the
file cut there (the writer's state dropped), load a fresh ledger and the index as of that cut, and assert: the loaded
records are a prefix of the reference, resume is wanted minus present with no cell refetched beyond the one in flight,
and the ledger follows the index by T443b's rule (a tile the index lacks takes its record off). Keep K small enough to
run in a few seconds. Out of scope: the emulator power-cut part, compaction and rewrite crashes beyond one kill each.
Verify: the new test green, and a mutation (break the torn-tail cut) turning it red, both in the report.
