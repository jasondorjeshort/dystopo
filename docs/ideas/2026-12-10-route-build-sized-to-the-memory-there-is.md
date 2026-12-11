---
date: 2026-12-10
kind: feature
related: []
---

# The route-network build sized to the memory there is, with a feedback loop

Source: the owner, 2026-12-10, on the phone's readings: "We can't just keep going up and up in memory with larger
build areas. Rather, we need to tailor the build to use the amount of memory there is. Some sort of good feedback loop
might be useful here?"

Read over wireless adb on the owner's phone (v0.1.56-alpha): the partitioned build of a large area took 1,179 s
(20,741 tiles, 1.6 M nodes), the build thread at 83 to 96 % of a core and the GC thread at 20 to 66 % beside it; the
heap guard's estimate read 212 MB against a 360 MB limit. Today the guard admits or refuses by an estimate of the
densest partition (T472) and the partition size is fixed. Wanted: the build picks its partition size, and any other
batch size, from the heap actually free, and adjusts as it goes from what it measures (heap after each partition, GC
time, the build rate), shrinking when GC climbs and growing when there is room, so a larger area costs more time, not
more memory, and the phone's other apps are not squeezed. Measure GC share and build time on the emulator at two heap
sizes before and after. Belongs with T457, which reworks the build (`AreaGraphStaging.kt`,
`PartitionedGraphBuild.kt`).

Plan: one Opus-class implementer, after T457 merges (T457 changes the partition unit from the fixed z11 of `PartitionedGraphBuild.ZOOM` to z14 cells, so sizing written now would be rewritten); wave 57's build-under-a-notification task only adds the heap and GC readings to its per-step progress log, which this pass then reads.
- `shared/.../routing/PartitionedGraphBuild.kt` and `AreaGraphStaging.kt`: the batch (cells per build step) is chosen from the heap actually free and adjusted after each step from what was measured (heap after the step, GC share, cells per second): halve on a GC share over a bound or a heap over a high-water mark, grow by one step back up when both stay under for a few steps; the controller is a pure class with a commonTest feeding it synthetic readings.
- `androidApp/.../routing/AreaRouting.kt` and `HeapGuard`: the guard's admit or refuse stays, the controller supplies the batch; `GET /route/status` reports the batch, GC share and peak heap per area.
- Verify: `./gradlew check`; on the emulator, one large public area (`areas.json`) built at two heap sizes (the emulator's default and a smaller `largeHeap`-off profile), before and after: build time, peak heap, GC share in the report; the smaller heap finishes without a refusal.
- Out of scope: the notification, the trigger and the partition format (T457 and wave 57's task).
