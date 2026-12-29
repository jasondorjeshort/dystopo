---
date: 2026-12-29
kind: bug
---

# After a change of server an unfinished area says "Paused at 0%"

Seen in T618's step `list-opens` (frame `list-opens-ended.png`): a large area with 84% of its tiles held reads "Paused at 0%" while another
server is set. By reading, `main` does the same: `Areas.keyPrefixes`, which `Areas.savedShare` counts by, names only the current server's
tiles, so nothing that another one brought counts. The tiles are held and drawn; only the figure is wrong, but it reads as a lost download.

The download's own figure (`AreaStanding.saved`, T618) counts the blocks of any source, so while the area downloads the row can rise to that
figure and fall back when it is paused. One count for both, of what is held whatever its source, would settle both; what the new server
would replace is a second figure, if it is said at all.
