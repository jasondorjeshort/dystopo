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

Question: fold the forecast zones into the weather and fire proposal (`2026-12-07-weather-forecasts-and-weather-layers.md`, answered (a), 2026-12-11) as a named later layer, and rest this file until that proposal's ADR lands? Recommendation: yes: the owner's note (2026-12-11) puts the daily forecast in the weather pass and "eventually"; the proposal already settles the shared parts (a server fetch and cache under the fair-use rule, an "as of" line, what a downloaded map keeps of a forecast), and the slope shading half is built (T104). The proposal should name the US avalanche centres' public zone feed and its terms as a candidate source, so this file's `sources.json` entry is not chosen twice.
Answer:
