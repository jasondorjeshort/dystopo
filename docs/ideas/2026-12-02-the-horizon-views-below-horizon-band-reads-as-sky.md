---
date: 2026-12-02
kind: bug
related: [2026-12-02-distance-shading-more-distinctive-and-in-the-horizon-view.md]
---

# The Horizon view's band below the horizon reads as sky and hides the 0 degree line

Source: the owner, after a small-plane flight of 2026-12-02 (cloudy the whole way, so no visual check of the views).

The owner: "In horizon view I very much don't like how the extra angle is shown white like the sky. This conflicts with the neutral color. It makes the actual 0 degree line hidden. Need some research on this probably." A benchmark of how sky plots and horizon tools fill the area below the horizon, then a colour that is neither sky nor terrain and a marked 0 degree line.

New: 2026-12-02, the owner, with a screenshot from 26,000 ft (the place is private; not recorded): reproducible without a flight by injecting an aloft position (`POST /location` with an altitude, Flying) over a public area such as rainier or montblanc at about 8,000 m; the screenshot shows the pale band between the outer ring and the 0 degree circle, with the 0 degree label and line hard to find.
