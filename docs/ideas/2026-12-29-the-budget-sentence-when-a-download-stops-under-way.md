---
date: 2026-12-29
kind: bug
---

# The budget's sentence misleads when a download stops under way

Since T619 a download can end at the offline budget while it runs. The row then shows the sentence made for a refusal before the
start, for example: "This area is about 53 MB; 1.7 MB of your 45 MB offline budget is in use. Make the area smaller, choose less
detail, or raise the budget in Settings › Storage." Three things in it mislead there (T619's review):

- "in use" leaves this area out, though 46 MB of it are on the phone and count in the budget.
- It does not say that what came is saved.
- "about 53 MB" may still be too low: about 68 MB came in the end in that run (on tiles made larger for the test), so a budget
  raised to just over 53 MB would stop the download again.

A stop under way wants a sentence of its own. Suspected beside it, not checked: an unfinished row can read "0 kB downloaded (about
20 MB planned) · 59% on this phone", where "planned" leaves out what other areas already hold.
