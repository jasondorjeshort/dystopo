---
date: 2026-12-02
kind: bug
related: [2026-12-02-distance-shading-more-distinctive-and-in-the-horizon-view.md]
---

# The Horizon view's band below the horizon reads as sky and hides the 0 degree line

Source: the owner, after a small-plane flight of 2026-12-02 (cloudy the whole way, so no visual check of the views).

The owner: "In horizon view I very much don't like how the extra angle is shown white like the sky. This conflicts with the neutral color. It makes the actual 0 degree line hidden. Need some research on this probably." A benchmark of how sky plots and horizon tools fill the area below the horizon, then a colour that is neither sky nor terrain and a marked 0 degree line.


Plan: first one read-only survey agent (Sonnet-class, `brief` skill, `benchmark.md`: the owner asked for research, ADR 0039), result as a finding in `docs/findings/` (the coordinator files it): how sky plots, flight-instrument horizons and terrain tools fill the band between the 0 degree level and the true horizon from altitude (sky, a distinct haze or dip band, ground tint), and how they mark the 0 degree line. Then one implementer (Opus-class) builds the finding's recommendation in `app/gnss/SkyPlot.kt` (the plot's discs: `drawCircle(pal.sky, ...)` fills the whole disc, so the ring between the skyline and the rim is the sky's colour, which T424's `beyondDeg` rim made visible below the level; the `pal.line` level ring is 1.6 dp), `GnssPalette` in the same file (a band colour neither sky nor terrain, day and night), and the 0 degree ring and its label made findable. No setting (ADR 0044: one rule); the new look is shown in the report with screenshots (ADR 0031). Reproduce without a flight: `POST /location` aloft over `rainier` or `montblanc` at about 8,000 m, `POST /horizon/ui` frames before and after, day and night, font 1.0 and 2.0. Tests: `StyleParity`-style palette contrast test if one exists, `check`, the `features-sky` frames viewed. Related: the distance-shading idea (`2026-12-02-distance-shading-more-distinctive-and-in-the-horizon-view.md`) wants colours on the same plot; pick the band colour so it does not collide. `SkyPlot.kt` is not in the T468/T469/T470 `HorizonScreen.kt` series, but the Horizon goldens those tasks regenerate are shared: rebase and re-record.
