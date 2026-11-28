# CI and Pages

The project runs on **GitHub Actions** (primary) and also ships a **GitLab CI** pipeline for a GitLab
mirror.

## GitHub Actions

| Workflow | When | Does |
|---|---|---|
| `ci.yml` | every push to `main` and every PR | Tests + coverage, lint, debug APKs (artifacts), strict docs build; PR titles must be Conventional Commits. |
| `release.yml` | push to `main` | Tests, then semantic-release: version, `CHANGELOG.md`, signed APKs, GitHub Release. See [Releasing](releasing.md). |
| `pages.yml` | push to `main` | Docs + latest test and coverage reports to **GitHub Pages** (`/reports/`). |

Shared setup (JDK 21, Gradle cache, Android SDK `platforms;android-37.2` + `build-tools;37.0.0`) lives
in `.github/actions/android-setup`. Enable Pages once: **Settings → Pages → Source: GitHub Actions**.

## GitLab CI

`.gitlab-ci.yml` defines the pipeline:

| Stage | Job | Runs on | Does |
|---|---|---|---|
| test | `unit-tests` | every push and MR | `testDebugUnitTest` + Kover reports. JUnit results appear in the MR/pipeline **Tests** tab; coverage % is read from the job log. |
| test | `lint` | every push and MR | Android Lint. The HTML report is an artifact. |
| build | `assemble-apk` | every push and MR | Debug APKs, one per ABI, as a downloadable artifact (30 days). |
| deploy | `docs-check` | non-default branches and MRs | `mkdocs build --strict` (catches broken links); doesn't publish. |
| deploy | `pages` | default branch | Builds the docs, adds the test and coverage reports under `/reports/`, publishes to **GitLab Pages**. |

Android jobs install the SDK into the project directory once and cache it, together with Gradle's
caches, keyed by SDK version.

## Publishing to GitLab Pages

1. The project must be hosted on GitLab, as a GitLab project or a mirror of the repository.
   Pages builds run from the project's own pipeline.
2. Push to the default branch. The `pages` job uploads `public/` and GitLab deploys it.
3. Find the URL under **Deploy → Pages**. It's usually
   `https://<namespace>.gitlab.io/<project>/`; the job passes `$CI_PAGES_URL` to MkDocs as
   `site_url`.

!!! warning "Who can see the site"
    GitLab Pages sites of public projects are public. For a private project, enable
    **Settings → General → Visibility → Pages → Only project members** (Pages access control)
    to keep the docs and reports private. The docs contain nothing secret, but the reports list
    class and file names.

## Running the pipeline steps locally

```sh
./gradlew :app:testDebugUnitTest :app:koverHtmlReportDebug :app:lintDebug :app:assembleDebug
.venv/bin/mkdocs build --strict -d public
```
