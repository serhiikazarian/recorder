# Recorder

Android voice recorder (OnePlus 15, ColorOS 17), Kotlin + Compose, module `app`, version in `app/build.gradle.kts`. One rule in one place; history in commits and `release-notes/`. Before changing anything in `app/src`, read `app/src/CLAUDE.md` (code rules, rules that bite, map).

## Serj (doesn't code, he/him)
- Plain everyday words, no jargon or code names; brief, step by step; say how long before anything slow.
- Ask only product choices, before building, on a card: 2–3 ways (best first) + Other, each saying what changes for him; previews for looks; wait. Quote only his words.
- Code tight and precise, no spaghetti: smallest change that works, reuse, one home per piece of logic, delete what goes dead.
- Report as `/ship` step 8. Stalled 5 min: tell him, change route. Warn near 400k context. Close the thread when done.
- Skills: systematic debugging or TDD when they fit, EGM only for a big design; no brainstorming, plans, worktrees or other reviewer swarms (this file wins).

## Push (steps: `/ship`)
- CI is the only build (no `dl.google.com` or Hugging Face here). Straight to `main`, no PRs, never force-push, `git log HEAD..origin/main` first; `python3 tools/style.py` before, `python3 tools/ci.py main` once in the background after; never poll. Failed: fix in the next commit.
- Release only for a new feature, a significant or sound change, or Serj's ask (unsure: don't, say so); reviewers and phone test only then. Else quick path, under 8 min.
- A red check blocks the release: CI publishes only when all pass. A failure is real until its log proves otherwise; never re-run. Fix a check freely; removing or weakening one (skip, looser limit, new SoundPrint print, less phone test) needs Serj's OK on a card. Its commit says `[checks changed: why]`, the report too (`tools/guards.py`). Never make a broken picture check pass.
- Always-read files have size caps (`tools/guards.py`): a new rule replaces or merges text; at the cap, detail moves to `/ship`, agents or linked files.
