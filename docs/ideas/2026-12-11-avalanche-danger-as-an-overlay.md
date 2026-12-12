---
date: 2026-12-11
kind: feature
related: [2026-12-11-avalanche-terrain-along-a-route-on-the-route-card.md, 2026-12-07-rockfall-runout-below-cliffs.md, 2026-12-07-snow-cover-from-satellite.md]
---

# Avalanche danger as an overlay

Source: coordinator (claude-opus-5-5), a triage; offered and accepted by the owner; not sanity-checked.

Priority: winter wave (the owner, 2026-12-11). The owner: "Avalanche danger as an overlay is notably what caltopo does (the slope shading) and is definitely something we should have."

The public avalanche forecast zones with today's danger level drawn over the map, cached with its issue time so it still shows offline and says how old it is; tapping a zone opens the forecast. The slope shading (T104, `slope=avalanche`) shows terrain only and says "not an avalanche forecast"; this adds the forecast itself. A new data source: a `sources.json` entry with licence and terms first, and the fair-use rule (own User-Agent, caching). No product name in user-visible text.

## Open

- The owner's note links it to the slope shading another app shows; whether the slope shading as built already covers what they mean, or the forecast zones are the gap, is worth one look at the phone.
- Coverage outside the US (European and Canadian services) and their terms.

2026-12-11, the owner, on learning the slope shading and the daily forecast are two things: "The daily forecast is part of the weather pass, no? But yes we should do that as well eventually." So the forecast zones ride with the weather and smoke proposal (`2026-12-07-weather-forecasts-and-weather-layers.md`); the slope shading is already built (T104).

Waits: the owner, 2026-12-11: "Fold in and rest" (the triage's recommendation). The forecast zones are a named later layer of the weather and fire proposal (`2026-12-07-weather-forecasts-and-weather-layers.md`), which names the US avalanche centres' public zone feed and its terms as a candidate source. Trigger: that proposal's ADR.
