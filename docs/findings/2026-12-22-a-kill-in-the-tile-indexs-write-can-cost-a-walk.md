---
date: 2026-12-22
status: open
area: android / tile index (app/online)
---

# A kill while the tile index's snapshot is written can cost the next start a whole walk

## Question

`TileIndexSnapshotTest.aLongJournalIsFoldedIntoANewSnapshot` went red once in T557's verifying `check`: the second cache
walked instead of reading the snapshot. Is that the test's own kill, or can the app come to a walk after a true kill?

## What was tried

At c53d635f, JVM unit tests on Windows, by a temporary probe test (not committed) beside the class, with its caches:

- The test's `kill` (`simulateKill`, then a join of the index's thread) with a second fold under way: no added delay (250 runs
  of the test's own steps on a busy PC, 1,500 with the kill at a random moment of the fold), then with two temporary pauses
  in `TileCache.fold`: between the new journal's creation and its header, and between the last `killed` check and the move.
- A true kill, every thread of a cache ended before the next one starts. Two in a row, with the class's own code: `writeHoldMs`
  holds a write halfway, kill; the next cache's `bootId` lambda sets `writeHoldMs` on it, so that its merge write is held
  halfway too, kill; a third cache starts. One kill in the turnover: the files made by hand (below).

## Result

**The red is the test's.** Its kill left the thread `tile-index-fold-...` alive, which went on turning files over while the next
cache read them; a true kill ends every thread. Without the pauses 0 of 1,750 walked. With them:

| The fold at the kill | Starts that walked | With the fold's thread joined |
|---|---|---|
| before the turnover (the new journal read before its header) | 20 of 20 | 0 of 20 |
| past its last `killed` check (the snapshot moved during the load) | 14 of 1,500 | 0 of 100 |

Which of the two the verifier's run met is not known: the assertion gave no reason. T557 joins the thread in `kill` and gives
the assertion its reason.

**The app can walk after a true kill too**, by two other orders. No run lost an entry; the cost is a walk of the whole store at
the next start.

1. **Two kills in a row (reproduced with the real code).** Generation g is in place.
   - A write turns the journal over (journal g becomes `.journal.old`, a new journal g+1) and is killed before its snapshot is
     moved into place: snapshot g, `.old` g, journal g+1. The next start reads all three: right so far.
   - That start writes one snapshot of both (`mergeOld`). `fold` first deletes `.old` (g), whose records are in no snapshot
     yet, then renames journal g+1 to `.old` and starts journal g+2. A kill before this snapshot is in place leaves snapshot
     g, `.old` g+1, journal g+2.
   - The start after sets them aside, "the journal before the last write does not follow the snapshot", and walks. It is right
     to: the records of journal g are gone. The window is the whole of the merge write.
2. **One kill (shown only with files made by hand).** Between the new journal's creation and its header the file is empty:
   snapshot g, `.old` g, an empty journal. The next start reads "the journal could not be read (the header ends early)" and
   walks, though `.old` holds every record. The window is the time between two file calls; no process was cut there. With
   the new journal absent instead of empty the snapshot is used.

Both contradict the KDoc of `fold`: "A kill at any point leaves a snapshot and journals that a load can follow."

## Next

T593 (wave 61, `docs/TASKS.md`), in `app/online/TileCache.kt` (T557 did not touch it):

- Keep `.old`'s records until the merge's snapshot is in place (for example: while `.old` still extends the snapshot in place,
  append the current journal's records to it instead of replacing it), and never let the journal's name hold an empty file
  (write the header to a temporary name, then rename), or read an empty journal beside an `.old` that extends the snapshot
  as one with no records. Then make the KDoc's sentence true, or narrow it.
- Unit tests in `TileIndexSnapshotTest`, red before: the two kills as above, the third start `fromSnapshot` with the disk's
  keys; and the hand-made files, a journal renamed to `.old` with an empty journal beside it, `fromSnapshot` too.
