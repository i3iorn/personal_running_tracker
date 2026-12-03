# Implementation Plan — personal_running_tracker

Priorities follow the privacy-first philosophy: data stays on-device, no social features, only minimal permissions.

## Category 1: Privacy & Security (current focus)

1. **Document privacy posture** — create PRIVACY.md (done).
2. **Encrypt the local database (SQLCipher)** — pending. Re-enable only with an explicit migration from existing plaintext databases, an Android Keystore protected per-install key, and a backup/restore design that preserves recoverability. The incomplete SQLCipher wiring was removed because it used a hardcoded shared passphrase and could not open existing plaintext databases.
3. **Harden backup export** — password-protect backup ZIP/GPX archives, restrict backup directory access, use scoped storage aware export.
4. **Local authentication** — optional device PIN/pattern lock for the app (settings toggle).

## Category 2: Performance & Battery

1. **Fix TrackingService battery drain** — batch GPS fixes (already clamped), use `PowerManager` wake locks with timeout, respect Doze/Mignore modes.
2. **Reduce location polling** — adaptive GPS interval based on current speed (high accuracy vs. saver profiles already exist).
3. **Sensor fusion efficiency** — batch sensor reads instead of per-frame sampling.
4. **Chart rendering** — use canvas pre-rendering for large charts instead of per-frame recompute.

## Category 3: Technical Improvements

1. **Room version alignment & migrations** — keep schema version monotonic; prefer adding columns/tables via migrations over destructive fallback (already noted).
2. **Type safety** — convert remaining unchecked strings to enums/values with validation (TrackingPreferences already clamps).
3. **Dependency hygiene** — remove unused dependencies; run OWASP dependency check regularly.
4. **Testing coverage** — raise unit test coverage toward 95%+; pin Robolectric sdk version.

## Category 4: UX

1. **Onboarding flow** — first-run guidance for the Start button and permissions.
2. **Run detail polish** — distance/speed charts, splits, per-run GPS playback.
3. **Settings reorganization** — collapsible sections, search (recent work already did collapse).
4. **Accessibility** — content descriptions, large text support.

## Category 5: Feature Enhancements (local-only)

1. **Import history** — bulk import from existing local exports (no cloud).
2. **Personal records** — automatic best-effort tracking from local data.
3. **Export formats** — GPX/CSV export already present; add JSON.
4. **Widget support** — home-screen widget for tracking status (no data leave device).

## Execution order

The user asked: implement recommendations in strict priority order, committing after each point. Next step is Category 1 item 2 (SQLCipher), but note it currently breaks 39 Robolectric tests due to missing native libs in the test environment; wire the factory only after test setup is updated (or skip encryption in tests).

## Verification

- `./gradlew testDebugUnitTest` must pass (currently 200 tests, 0 failures on baseline).
- `./gradlew assembleDebug` must produce an APK.
- No `git push` until the user confirms.
