# Building

## Requirements

| | Version |
|---|---|
| JDK | 17 or newer (CI uses 21) |
| Android SDK | `platforms;android-37.2`, `build-tools;37.0.0` |
| NDK / CMake | `ndk;30.0.16248370`, `cmake;3.31.6` (builds the native separation engine; the first build also fetches ggml with `FetchContent`) |
| Gradle | 9.9.3 (via the wrapper; no install needed) |
| Android Gradle Plugin | 9.5.3 (built-in Kotlin) |
| Kotlin | 2.4.21 |
| minSdk / targetSdk | 26 / 37 |

Point Gradle at the SDK with `ANDROID_HOME`, or a `local.properties` file containing
`sdk.dir=/path/to/sdk`. That file is git-ignored.

Installing the SDK pieces with the command-line tools:

```sh
sdkmanager "platforms;android-37.2" "build-tools;37.0.0" "platform-tools" "ndk;30.0.16248370" "cmake;3.31.6"
```

## Common tasks

```sh
./gradlew :app:assembleDebug          # APKs → app/build/outputs/apk/debug/app-<abi>-debug.apk
./gradlew :app:assembleDebug -PappVersion=1.2.3   # override the version (default: app/version.properties)
./gradlew :app:installDebug           # install on a connected device / emulator
./gradlew :app:testDebugUnitTest      # unit + Robolectric tests
./gradlew :app:koverHtmlReportDebug   # coverage → app/build/reports/kover/htmlDebug/
./gradlew :app:lintDebug              # Android Lint → app/build/reports/lint-results-debug.html
```

## Documentation site

```sh
python3 -m venv .venv && .venv/bin/pip install -r docs/requirements.txt
.venv/bin/mkdocs serve          # live preview at http://127.0.0.1:8000
.venv/bin/mkdocs build --strict # what CI runs; fails on broken links
```

## Project layout

```
app/                 the Android app module
app/schemas/         exported Room schemas (committed; used by migration tests)
docs/                this documentation (MkDocs Material)
mkdocs.yml           docs site config
.github/             GitHub Actions: CI, release (semantic-release), Pages
.gitlab-ci.yml       GitLab mirror pipeline
release.config.cjs   semantic-release config (package.json/lock: release tooling only)
AGENTS.md CLAUDE.md  guidance for AI coding agents
gradle/libs.versions.toml   dependency versions
```
