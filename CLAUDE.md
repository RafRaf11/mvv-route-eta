# Notes for Claude Code

Android app (Kotlin, Jetpack Compose). Start with `README.md`, then `ROADMAP.md` (current state,
device checks still open, and the reasons behind non-obvious decisions) and `CHANGELOG.md`.

## Workflow the owner wants
- Do the work on a new branch from `main`, never directly on `main`.
- Before handing over: `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease`
  must pass with no compiler warnings. Give the owner the release APK
  (`app/build/outputs/apk/release/app-release.apk`) to try on their phone.
- As soon as the owner says the feature works as they want: open a PR, wait for CI (both
  jobs), then merge it yourself (merge commit). `.claude/settings.json` allows
  `gh api -X PUT repos/RafRaf11/mvv-route-eta/pulls/<n>/merge`.
- Tick confirmed device checks in `ROADMAP.md` section 1, and add a numbered entry to the
  feature history in `CHANGELOG.md` for every change.
- Every Room schema change needs a migration (see `ROADMAP.md` -> Database).

## Environment quirks
- `gh pr create` fails here (GraphQL is blocked); use the REST API:
  `gh api repos/RafRaf11/mvv-route-eta/pulls -f base=main -f head=<branch> -f title=... -F body=@file`.
- A fresh clone may only fetch some branches: after pushing a new branch, add
  `+refs/heads/<branch>:refs/remotes/origin/<branch>` to `remote.origin.fetch` so it is tracked.
- Maven Central sometimes answers 429 (rate limit); wait a minute and rerun Gradle.
- Force-pushing is blocked: update a stale branch by merging `main` into it, not by rebasing.
- Colours, theme, top bar and settings page are in `Nightline.kt`, the same file in all of the owner's Compose apps: change it
  everywhere or not at all. Its few texts use `tr(en, de)` (`Lang.kt`); all others stay in `strings.xml`.
