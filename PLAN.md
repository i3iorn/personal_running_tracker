# Implementation Plan — personal_running_tracker

Priorities follow the privacy-first philosophy: data stays on-device, no social features, only minimal permissions.

## Category 1: Privacy & Security (current focus)

1. **Document privacy posture** — create PRIVACY.md (done).
2. **Encrypt the local database (SQLCipher)** — implemented with a random per-install passphrase wrapped by Android Keystore and a verified migration for plaintext and prior shared-key databases. The plaintext source is retained until Room opens the encrypted database successfully.
3. **Harden backup export** — implemented password-protected authenticated backup archives in app-private storage, explicit plaintext legacy restore, and SAF folder/document pickers for backups and CSV/GPX exports.
4. **Local authentication** — implemented optional system device credential gate (PIN/pattern/password), controlled in settings and applied to all data screens.

## Category 2: Performance & Battery

1. **Fix TrackingService battery drain** — implemented bounded partial wake locks, batched GPS callbacks, power-saver-aware GPS requests, adaptive intervals, and cleanup when tracking ends.
2. **Reduce location polling** — implemented adaptive GPS interval based on profile and movement speed, with relaxed stationary and walking intervals.
3. **Sensor fusion efficiency** — implemented sensor-hub batching (200 ms motion, 500 ms heading, 1 s cumulative step counter) and removed the unused magnetometer listener.
4. **Chart rendering** — implemented bitmap prerendering when data or view size changes; draw frames now reuse the cached chart.

## Category 3: Technical Improvements

1. **Room version alignment & migrations** — schema remains monotonic at v5; added a data-preserving 3→4 migration for crash-recovery state alongside 4→5; destructive fallback is removed.
2. **Type safety** — unit settings now use enums with safe fallback when persisted preferences contain invalid or legacy values; numeric tuning inputs remain range-clamped.
3. **Dependency hygiene** — removed unused lifecycle ViewModel runtime dependencies; OWASP dependency-check remains configured with runtime-only scanning and a CVSS threshold.
4. **Testing coverage** — Robolectric is pinned to SDK 35; 203 unit tests pass. The 95%+ coverage target remains unverified because no coverage instrumentation/report is configured.

## Category 4: UX

1. **Onboarding flow** — added one-time first-run guidance that explains Start, location permission, foreground tracking, saving, and local-only history.
2. **Run detail polish** — added sampled cumulative-distance and GPS-speed profiles plus a marker that replays saved GPS fixes; route map and split/event details remain.
3. **Settings reorganization** — added search that filters matching settings sections; sections remain collapsible when browsing normally.
4. **Accessibility** — added screen-reader labels and expanded/collapsed state to settings controls, a live status announcement, chart/route descriptions, and focusable settings headers; layouts use scalable `sp` text.

## Category 5: Feature Enhancements (local-only)

1. **Import history** — the GPX picker now accepts multiple local files; imports are processed independently, each run and GPS set commits atomically, and failures are summarized.
2. **Personal records** — implemented: run finalization updates a local incremental cache across user-configured distances, and statistics displays records.
3. **Export formats** — implemented versioned JSON export with run summaries, route coordinates, splits, events, and diagnostics alongside existing CSV/GPX.
4. **Widget support** — home-screen widget for tracking status (no data leave device).

## Execution order

The user asked: implement recommendations in strict priority order, committing after each point. Category 5 items 1–3 are implemented. SQLCipher and archive cryptography instrumentation tests compile but still require a device/emulator to execute. Robolectric uses SDK 35. The project currently has no coverage report, so the 95%+ target still needs instrumentation and measurement. The next item is Category 5 item 4 (tracking status widget).

## Verification

- `./gradlew testDebugUnitTest` passes (202 unit tests); `assembleDebug` passes.
- `./gradlew assembleDebug` must produce an APK.
- No `git push` until the user confirms.
