---
date: 2026-12-28
kind: bug
related: []
---

# The planned size of a reshaped area ignores what its tiles really took

The owner, v0.1.61-alpha, after making a large area about 2.2 times as big: "This area is not 4x the old one. Why is it 4x the estimated
gigabytes now?" The row sets a measured size beside an estimate: 11.2 GB on the phone, "about 17.1 GB planned" for the same finished shape.
`AreaManifest.estimate` takes 160 kB for every elevation tile, an upper end from steep ground; here they average about 105 kB. So the new shape is
planned at about 38 GB, 3.4 times what the old one took, where about 25 GB is likely. Worked out from the shapes in a recording and the
code, not measured on the phone; the figure of 4 is not explained in full.

To weigh: price tiles still to come by the mean of the area's own tiles once it holds enough (as `AreaStanding` does for `mapBytesLeft`), in Edit
shape, on the row and in the budget's refusal; and show no estimate beside the size of a finished area.
