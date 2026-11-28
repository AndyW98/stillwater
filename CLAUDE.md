# CLAUDE.md

@AGENTS.md

## Working in this repo with Claude Code

- Read `AGENTS.md` (imported above) first, especially the **locked decisions** and **scope
  boundary**: stop and ask the owner before changing either.
- Work in small, reviewable steps; commit each with a Conventional Commit message
  (it determines the next release version). Push to `main` unless told otherwise.
- Before every commit, run and check the results yourself:
  ```sh
  ./gradlew :app:testDebugUnitTest :app:lintDebug   # 0 test failures, 0 lint errors
  ```
  Don't rely on a piped command's exit status to gate a commit.
- Verify, don't guess: look up library/action versions and APIs (e.g. `javap` on the jar, the
  action's `action.yml`) before using them, and say so when something can't be verified here.
- UI changes: render with `scripts/render-screens.sh` and look at the PNGs in
  `app/build/shell-renders/`; update `docs/assets/screens/` when the docs show that screen.
- Keep docs in step with behaviour: user guide (`docs/user-guide/`) and developer guide
  (`docs/developer/`); `mkdocs build --strict` must pass.
- Things that need a real device (yt-dlp downloads, mDNS between phones, PiP, biometrics,
  background service under battery management) can't be tested in a container: say so explicitly.
