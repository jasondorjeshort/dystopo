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
