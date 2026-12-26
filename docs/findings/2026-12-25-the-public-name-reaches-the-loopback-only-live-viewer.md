---
date: 2026-12-25
status: resolved
area: server / home hosting
promoted_to: docs/reference/home-site.md
---

# The public name forwards to the live viewer, which listens on loopback only

## Question

The site answers in a browser on the PC itself at `http://localhost:8765/`, but its public
dynamic-DNS name times out, over HTTP and HTTPS alike. Where does the path break?

## What was tried

On the owner's PC (Windows 11), read-only; nothing in this repository or its processes was changed.

- The path outside this repository: the router forwards 80 and 443 to a separate Apache proxy on the
  home network. That proxy ends TLS and picks the backend by host name.
- The proxy's configuration and certificates, read on the proxy.
- `curl` to the public name, and to two other names that go through the same proxy.
- The listening sockets on the PC, with the owning process of each.
- Inbound Windows Firewall allow rules for the port, or named for Java or the project.
- `GET /catalog` on the local server (entry count only).

## Result

**The break is the last hop, from the proxy to this PC.**

- The proxy is set up for this site: a virtual host on 80 and on 443, a valid certificate, and
  `http://<PC's LAN address>:8765/` as the backend. The TLS one sends `Host` and `X-Forwarded-Proto`,
  as `docs/SERVER.md` (Behind a reverse proxy with TLS) asks.
- The two other names answer 200 through the same proxy, so DNS, the router and the proxy work.
- Port 8765 is held by the coordinator's live viewer, `devtool serve --live --port 8765`, bound to
  `127.0.0.1`. The proxy connects to the LAN address, where nothing listens.
- `serve` has no option for the bind address (`ServeCommand.kt`; `docs/reference/live-server.md`
  records it as 127.0.0.1 only).
- No enabled inbound allow rule was found for the port or for Java. A server bound to the LAN address
  would therefore still need a firewall rule.

**The live viewer is not what should be public.** ADR 0052 decides on an instance separate from
development, with public data only and an `out/` that starts empty. The viewer runs from the main
checkout and serves the development `out/` at `/out/<file>`; `/catalog` listed 4 packs on this day.
Making it listen on the LAN address would fix the symptom and publish that folder.

**The separate instance does not fit this proxy as written.** `~/.dystopo/site` does not exist on
this PC. `tools/site/install.ps1` binds the server to `127.0.0.1` (port 8801 by default), puts its own
Caddy on 443 in front, and expects the router to forward 443 to this PC, where it now goes to the
proxy. It also refuses port 8765, which belongs to the coordinator.

**Resolved the same day** by T606 (`tools/site/install.ps1 -ExternalProxy`), the owner's administrator run
and the change on the proxy. Measured with the site up on port 8801:

- From the proxy's machine `/healthz` answers 200 in 10 ms, so the firewall rule admits it; `status.ps1`
  passes on the PC.
- Through the public name: the page, `/catalog` (0 packs) and one map, one terrain and one contour tile
  answer 200 (2 to 10 s for a tile nobody had asked for); the site's own links in `/style.json` are HTTPS
  there and plain HTTP on the LAN address; `/metrics` is 403; `/catalog/refresh` without the token is 401.
- Port 80 redirects to HTTPS with path and query kept. The live viewer still listens on `127.0.0.1` only.
- Not tested: from a network outside the house (the public name was asked from inside, through the
  router), and from a LAN computer other than the proxy's.

## Next

What the fix had to cover, as written before it:

1. Run the standalone server (`server/`, which has a `bind` key) as the separate instance of ADR 0052,
   with its own `cache/` and `out/`, on a port other than 8765.
2. Let `tools/site/install.ps1` install it behind an existing proxy: no Caddy, and a bind address the
   proxy can reach.
3. Admit that port in the firewall from the proxy's address only.
4. Point the proxy's two virtual hosts at the new port, and refuse `/metrics` there, as
   `tools/site/Caddyfile` does.
5. Bring ADR 0052 and `docs/reference/home-site.md` in line: both describe Caddy on this PC.

2026-12-25: T606 built items 2, 3 and 5 as `tools/site/install.ps1 -ExternalProxy`
(`docs/reference/home-site.md`, Behind a proxy on another machine). The firewall rule admits the local
subnet, not the proxy's address alone, because the owner wants other computers on the LAN to see the site.
Item 1 was the owner's run of it on the PC, and item 4 was done on the proxy.
