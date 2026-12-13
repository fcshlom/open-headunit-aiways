# Continuous Integration

## `android-ci.yml` — Android CI

Runs on every pull request and on pushes to `main`. Two parallel jobs:

| Check                         | What it does                                                                                                                                         | Intended to block? |
| ----------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------- | :----------------: |
| **Build (github debug)**      | `./gradlew :app:assembleGithubDebug` — compiles the app (including native code and the `:contract` module) and uploads the debug APK as an artifact. |        Yes         |
| **Unit tests (github debug)** | Runs `./gradlew :app:testGithubDebugUnitTest`, then the connection lifecycle harness. Uploads JVM reports and harness diagnostics.                   |        Yes         |

"Intended to block" reflects the design; a failing check only actually
prevents merge once the [branch-protection rule](#branch-protection) below is
configured.

The build is **debug, unsigned, and uses no repository secrets**, so it runs
unchanged on pull requests opened from forks.

### Branch protection

To make CI enforce quality on `main`, add a branch-protection rule requiring
these status checks:

- `Build (github debug)`
- `Unit tests (github debug)`

### Notes

- **Connection lifecycle harness.** After Gradle populates the Kotlin dependency cache,
  `python3 app/src/test/host-connection/run.py` checks connection retirement, USB races
  and Self launch ownership without a device. Failure fails the unit-test job; the
  `host-connection-diagnostics` artifact includes the log, extracted sources and metadata.
  Gradle alone does not invoke this harness.
- **`github` flavor only.** CI builds the `github` flavor. The `playstore`
  flavor also builds (`./gradlew :app:assemblePlaystoreDebug`); it is simply
  not part of the CI job yet.
- **`main` may show red** on `Build`/`Unit tests` until the known
  `SettingsFragment.kt:767` smart-cast compile error (issue #659) is fixed.
  This is expected, not a CI misconfiguration.
- **No lint job (yet).** Android Lint is not run in CI. The long hang in
  `:app:lintAnalyzeGithubDebug` was not the generated protobuf sources: it was
  `androidx.fragment`'s `UnsafeFragmentLifecycleObserverDetector` (the detector
  behind `FragmentLiveDataObserve`, `FragmentBackPressedCallback` and
  `FragmentAddMenuProvider`), which walks `HomeFragment`'s call graph with no
  depth limit in the fragment version this module can use. Those three checks
  are disabled in `app/build.gradle.kts` while the app keeps minSdk 16, since
  the first fragment release with the cap (1.9.0) needs minSdk 23. Run lint
  locally with `./gradlew :app:lintGithubDebug`; the project sets
  `lint { abortOnError = false }`, so findings are advisory by design. A CI
  lint job can be added now that the run is fast again.
- **Toolchain:** Temurin JDK 21, plus the pinned NDK `29.0.14206865` and
  CMake `3.22.1` installed via `sdkmanager`. The
  `sdkmanager` install is retried up to three times because its downloads
  occasionally arrive corrupt on GitHub-hosted runners.
- **Action pinning:** all actions (GitHub first-party and third-party alike)
  are pinned to major-version tags. Maintainers who want stricter supply-chain
  hygiene can repin them to full commit SHAs.

## `upstream-watch.yml` — changes in the original Open Headunit

Runs on the 1st of every month (and by hand from the Actions tab). It fetches
`andreknieriem/open-headunit`, lists the commits this fork has not reviewed yet and sorts them for
the Aiways head unit with `.github/upstream-watch/upstream_check.py`: likely worth porting, to look
at, and skipped (CarPlay, USB, other head units, Native AA, translations, docs). Commits that touch a
file this fork changed too are marked ⚠, since cherry-picking them will conflict.

The list goes into one open issue labelled `upstream-watch`, and into the run summary. Issues must be
turned on for the repository; without them the run fails on purpose so GitHub emails you, and the
list is only in the summary.

After reviewing, write the upstream commit you reviewed up to into
`.github/upstream-watch/reviewed`. Merging upstream into `main` moves the starting point by itself.
It never builds, publishes or pushes anything.

