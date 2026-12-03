package io.github.jasondorjeshort.dystopo.app

import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateMap

/**
 * T440: Compose state for an `object`'s fields (or anything else made at a moment nobody controls), readable from every
 * snapshot, including one taken before the state existed.
 *
 * An `object`'s fields are made when the object is first touched. Made on a thread outside any snapshot (a launch stage, a
 * worker, a debug route's thread), a plain [mutableStateOf] gets one record stamped with the global snapshot's current id;
 * a composition whose snapshot was taken a moment before cannot see that record, and its first read of the field throws
 * "Reading a state that was created after the snapshot was taken" (finding
 * `docs/findings/2026-12-02-updater-state-read-before-it-exists-crashes-a-cold-start.md`: `Updater.started` read by the
 * update offer while the launch's `updater` stage was making `Updater`). Made inside a snapshot, Compose adds a second,
 * pre-existing record that every snapshot can read; so here a state made outside one is made inside a short mutable
 * snapshot of its own, applied at once. Inside a snapshot already (a composition, a read-only snapshot) it is made in place.
 * A snapshot older than the state reads its first value (`ObjectStateTest`); a write from that one snapshot is not kept
 * (the made state's own record is newer), which no composition here does: they write object state from effects and callbacks.
 *
 * Every Compose state held in an `object` of the app is made through these (T440 changed them all); new ones should be too.
 */
fun <T> visibleToEverySnapshot(make: () -> T): T =
    if (Snapshot.current.readOnly) make() else Snapshot.withMutableSnapshot(make)

/** [mutableStateOf] for an `object`'s field ([visibleToEverySnapshot]). */
fun <T> objectStateOf(value: T): MutableState<T> = visibleToEverySnapshot { mutableStateOf(value) }

/** [mutableIntStateOf] for an `object`'s field ([visibleToEverySnapshot]). */
fun objectIntStateOf(value: Int): MutableIntState = visibleToEverySnapshot { mutableIntStateOf(value) }

/** [mutableStateMapOf] for an `object`'s field ([visibleToEverySnapshot]). */
fun <K, V> objectStateMapOf(): SnapshotStateMap<K, V> = visibleToEverySnapshot { mutableStateMapOf() }
