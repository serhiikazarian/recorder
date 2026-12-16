# Recorder

Android voice recorder (OnePlus 15, ColorOS 17), Kotlin + Compose, module `app`, version in `app/build.gradle.kts`. One rule in one place; history in commits and `release-notes/`. Before changing anything in `app/src`, read `app/src/CLAUDE.md` (code rules, rules that bite, map).

## Serj (doesn't code, he/him)
- Plain everyday words, no jargon or code names; brief, step by step; say how long before anything slow.
- Ask only product choices, before building, on a card: 2–3 ways (best first) + Other, each saying what changes for him; previews for looks; wait. Quote only his words.
- Code tight, no spaghetti: smallest change that works, reuse, one home per logic, delete what goes dead.
- Before pushing, `rg -n` in `app/src` every name and shared piece touched (renamed, removed too) and look at each screen and feature using them; `Checked:` names them.
- Report in 3 short lines (`/ship` step 8). Stalled 5 min: tell him, change route. Warn near 400k context. Close the thread when done.
- Skills: systematic debugging or TDD when they fit, EGM only for big designs; no brainstorming, plans, worktrees or reviewer swarms (this file wins).

## Push (steps: `/ship`)
- CI is the only build and first compile (no `dl.google.com` or Hugging Face here). Straight to `main`, no PRs, never force-push, `git log HEAD..origin/main` first; `tools/style.py` before, `tools/ci.py main` once in the background after; never poll. Failed: fix in the next commit.
- Release only for a new feature, a significant or sound change, or Serj's ask (unsure: don't, say so); reviewers and phone test only then. Else quick path, under 8 min.
- A red check blocks the release: CI publishes only when all pass. A failure is real until its log proves otherwise, never re-run. Fix a check freely; removing or weakening one (skip, looser limit, new SoundPrint print, less phone test) needs Serj's OK on a card. Its commit and report say `[checks changed: why]` (`tools/guards.py`). Never make a broken picture check pass.
- Always-read files have size caps (`tools/guards.py`): a new rule replaces or merges text; at the cap, detail moves to `/ship`, agents or linked files.
