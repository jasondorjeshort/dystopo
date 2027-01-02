---
date: 2027-01-01
kind: feature
related: [2026-11-01-pack-builder-draws-a-polygon-on-the-site.md, 2026-12-29-an-area-can-be-shared-by-name-from-a-server-or-a-person.md]
---

# Building a map on the server works but is not usable yet

The owner tried "Build a map here" on their own site (`tools/demo/index.html`, `POST /build`) for the first time on 2027-01-01, and did
not know that it existed ("maybe it snuck in somewhere and I don't know how to get to the interface"). No map was built. In the order met:

1. **Nothing leads to it.** The box shows only with a stored token or `?tools=1` in the address (T200); the page does not say so.
2. **The token is only in a file** on the server's PC (`site.env`). The page asks for it only after the button is pressed, in an answer
   written for a developer ("this route needs Authorization: Bearer <token>").
3. **The usual box is refused.** The view was 0.325 square degrees; Overpass takes 0.05 (`overpass.maxAreaSqDeg`), about 20 km a side.
   The owner: "That's a massively small area." The page could say so before the button is pressed, and in km: the refusal speaks of
   square degrees, an environment variable and a request parameter.
4. **The way out is not offered.** A regional extract in `<cacheDir>/extracts` lifts that limit with no restart (`docs/SERVER.md`, Outdoors
   maps), and `extractDownloads.urls` fetches one on demand. `tools/site/install.ps1` sets up neither, and the page cannot ask for one.
   Washington's was 368 MB that day.
5. **A blank name is a place.** Left empty, the name is the view's centre to 0.01 degree (`buildpack`'s `auto`), and `GET /catalog` shows
   names and exact boxes to anyone until T608 (9).

Seen from outside without a token the same day: `/catalog` answers with an empty list, `/stats` is refused by the proxy.

## Open

- **What a map on the server is for.** Since v0.1.62 the app downloads an area as tiles and needs no map file there (T589); what one still
  adds is ready routing pieces (T583a). Settle this before the box is improved: it may become "keep this region ready", or go.
- Whether a region's extract is chosen at install, on the page, or by itself from what is viewed.

Waits: the server-focused wave, after T608 (the owner, 2027-01-01: "We aren't making server changes now though. Record what we've learned
but we'll need to come back to this in a server-focused wave. There's a lot of server work to do though to make it usable.").
