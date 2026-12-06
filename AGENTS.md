# AGENTS.md

## Project

- Single-module Android app (`:app`), Kotlin with XML views and view binding. No Compose.
- Package root: `dev.schrammel.personal_running_tracker`. `minSdk 33`, `targetSdk 35`, `compileSdk 37`; CI uses JDK 17.
- App version (`versionCode`, `versionName`) lives in `app/build.gradle.kts`; bump it there when preparing a release.
- Entrypoints: `RunningTrackerApp`, `MainActivity`, and the foreground `tracking/TrackingService`. Recording must stay offline-capable.

## Build and verify (Windows)

- Use the wrapper:
  - `.\gradlew.bat :app:compileDebugKotlin`
  - `.\gradlew.bat :app:assembleDebug`
  - `.\gradlew.bat :app:testDebugUnitTest`
- The CI gates are those three commands. There is no ktlint/detekt or separate Android lint task.
- Run one test class with:
  `.\gradlew.bat :app:testDebugUnitTest --tests "dev.schrammel.personal_running_tracker.domain.stats.StatisticsEngineTest"`
- `app/src/androidTest` contains instrumentation tests; they need a device/emulator (`connectedDebugAndroidTest`) and are not run in CI.
- Do not run `assembleRelease` locally without `RELEASE_KEYSTORE_FILE`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD`; the build fails early. Use `assembleDebug` for local verification.
- OWASP scan: `.\gradlew.bat dependencyCheckAnalyze --no-configuration-cache` (the plugin uses `Task.project`, which the configuration cache forbids). First run downloads the NVD database; `NVD_API_KEY` is recommended.

## Architecture and conventions

- Keep domain logic pure and unit-testable; put it in `domain/`, `stats/`, `weather/`, or `offline/`. Android glue belongs in activities, `tracking/`, and `data/`.
- Unit tests are JUnit4 under `app/src/test`. Android-dependent tests use Robolectric 4.18; `app/src/test/resources/robolectric.properties` pins `sdk=35`.
- Every tunable numeric constant should become a step-snapped slider in `SettingsActivity`, a clamped getter in `settings/TrackingPreferences.kt`, and a clamp/default test in `TrackingPreferencesTest`.
- Room schema is `version = 10` in `data/AppDatabase.kt` with migrations 3→10 and `exportSchema = false`. Add a data-preserving `Migration` and bump the version; never add `fallbackToDestructiveMigration`.
- The database is SQLCipher-encrypted via `DatabaseEncryption`. Do not change the Room builder or encryption path casually; Robolectric deliberately bypasses SQLCipher, so unit tests do not exercise it.
- MapLibre is 13.8.0 and uses `https://demotiles.maplibre.org/style.json`. New map screens must forward all `MapView` lifecycle methods and be registered in `AndroidManifest.xml`.
- UI is view-based: edit XML in `app/src/main/res/layout` and use generated view binding (`buildFeatures.viewBinding = true`).

## Privacy and releases

- Offline-first, with no analytics, telemetry, or social SDKs. Any new network use or permission must be opt-in and reflected in `PRIVACY.md`.
- Pushing to `main` triggers the Pre-Release workflow, which tags `v<versionName>-<sha>` and publishes a GitHub pre-release. Pushing a `v*` tag triggers the signed Release workflow.
- Check `features-implementation-plan.md` for the roadmap, and update it (move finished phases to Completed) and `PRIVACY.md` when behavior changes.

## Git

- Work on `main`. History uses prefixes such as `feat: Phase N — ...`, `fix: ...`, `docs: ...`, and `build: ...`.
- Never edit or commit ignored local files: `local.properties`, `release.keystore`, `keystore.properties`.
