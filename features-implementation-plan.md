# Implementation Plan — personal_running_tracker

Source: `features-missing.txt` (19 items in 8 categories).  
Scope: everything listed there that is not already implemented, plus what already exists that satisfies part of an item.

Project conventions to obey (from PLAN.md, TrackingPreferences.kt, SettingsActivity.kt):

* Privacy-first / offline-first: all data stays on-device, no social features, minimal permissions.
* Every hardcoded numeric value becomes a step-snapped Settings slider (default = mid-range), mirrored in `TrackingPreferences` with a clamped getter, and `SettingsActivity` is kept in sync whenever code adds a value.
* Pure, deterministic domain logic (StatisticsEngine pattern) so it is unit-testable without Robolectric; Android glue stays thin.
* Room schema stays monotonic with data-preserving migrations (current version 5); no destructive fallback for new tables/columns.
* UI: View + view binding (no Jetpack Compose in this module), MapLibre android-sdk 13.8.0 for maps.
* Tests: domain unit tests run on JVM; Robolectric pinned SDK 35 for UI/data; target coverage 95%+.
* No `eval`/`exec`/pickle/weak randomness — N/A for Kotlin; no hardcoded secrets, no network unless explicitly gated behind a user setting.

---

## 0. Source inventory: what exists vs what is missing

| # | Feature (from features-missing.txt) | Status in codebase | Plan section |
|---|-------------------------------------|--------------------|--------------|
| 1.1 | Daily/race targets — distance, pace, duration goals per activity | Absent | 1 |
| 2.1 | Stopwatch / indoor tracking (treadmill, elliptical, weight room, no GPS) | Partial: SensorAdapter + step counter + SensorFusion work sensor-only, but `MainActivity` demands `ACCESS_FINE_LOCATION` before every start and there is no explicit indoor mode | 2 |
| 3.1 | Music app integration (Spotify/Apple Music) | Absent | 3 |
| 4.1 | Custom goals with progress tracking (weekly/monthly/annual distance/time/segment) | Partial: `StatisticsEngine.compare` gives period-over-period deltas; PR cache exists; no goal entities or progress UI | 4 |
| 5.1 | Monthly / cumulative statistics comparison vs previous months | Present: StatisticsActivity "vs previous period" (Comparison, previousWindowTotals) | 5.1 (verify only) |
| 5.2 | Fitness & Freshness (fitness, freshness, fatigue over time) | Absent | 5.2 |
| 5.3 | Grade Adjusted Pace (GAP) — equivalent flat-ground pace for hills | Absent (elevation gain/loss computed per run but no GAP pace) | 5.3 |
| 5.4 | Pace zone analysis | Absent | 5.4 |
| 5.5 | Lap data analysis (lap breakdowns) | Partial: auto splits exist at `splitLengthMeters`; no manual laps or per-lap UI | 5.5 |
| 5.6 | Matched Activities (benchmark past performances on repeated routes) | Absent | 5.6 |
| 5.7 | Personal bests / milestone notifications | Partial: PR cache + `updatePersonalRecordCache`; no notifications on new PR | 5.7 |
| 6.1 | Route creation (draw your own routes) | Absent (MapLibre route *display* + replay exists; no drawing/saving) | 6.1 |
| 6.2 | Suggested routes (personalized recommendations) | Absent | 6.2 |
| 6.3 | Offline route maps (download routes for offline use) | Absent (online tile style only) | 6.3 |
| 6.4 | Personal heatmaps (ground covered) | Absent | 6.4 |
| 7.1 | Weather during activity | Absent; `INTERNET` permission was removed in the security pass | 7.1 |
| 7.2 | Live location sharing with safety contacts (Beacon-style, safety not social) | Absent | 7.2 |
| 8.1 | Post-run feel/rating (smiley-to-sad scale) | Absent | 8.1 |
| 8.2 | Camera/photo capture during runs | Absent | 8.2 |
| 8.3 | Custom app icons | iOS-only (Strava); not applicable to this Android codebase | 8.3 (document) |

---

## 1. Category 1 — Training & Workout Planning (1.1 Daily/race targets)

**Goal:** Let the user set a per-activity target (distance, pace, or duration) and see progress toward it.

### Domain
* New pure class `Target` (data class) and `TargetTracker`:
  * `Target(id, kind: DISTANCE | PACE | DURATION | RACE, targetValue: Double, unit, periodStartMs, periodEndMs, activityType?, completed: Boolean, completedAtMs?)`
  * `TargetTracker.progress(target, runsInPeriod): Progress` — cumulative distance / best pace / total duration over the window; `isComplete` when threshold met.
* Keep it stateless; persistence goes through Room.

### Data
* New Room entity `TargetEntity` (table `targets`), new `TargetDao` (insert, update, delete, getAll, getById, getActive), new `RoomDatabase` migration 5→6 adding the table.
* `RunEntity` gets no change here (targets are independent of runs; progress is computed at read time).

### UI
* New `TargetsActivity`: list of active targets with progress bars; FAB to create/edit a target (kind picker, value input, period picker).
* Surface target progress in `StatisticsActivity` (append a "Targets" block) and optionally in `MainActivity` control bar while a run is active.

### Settings
* `defaultTargetKind`, `defaultTargetValue` (clamped, slider-backed) in `TrackingPreferences`.

### Tests
* JVM unit tests for `TargetTracker.progress` edge cases (empty period, exact boundary, over-target).
* Room DAO tests via `AppDatabaseTest` pattern (Robolectric).

### Done
* Target can be created, edited, deleted; progress updates as runs finish; completed targets are archived, not deleted.

---

## 2. Category 2 — Activity Types & Modes (2.1 Stopwatch / indoor tracking)

**Goal:** Track treadmill, elliptical, weight room, or stopwatch activity without GPS and without the location permission flow.

### Domain
* New enum `ActivityType { OUTDOOR_RUN, TREADMILL, ELLIPTICAL, WEIGHT_ROOM, STOPWATCH }`.
* `TrackingService` gains an indoor branch: when `activityType != OUTDOOR_RUN`:
  * skip `startLocationUpdates` entirely (no `ACCESS_FINE_LOCATION` usage in this mode),
  * distance comes solely from step counter × stride length via `SensorFusion` (pending sensor distance counts as confirmed when no GPS anchor ever arrives — add `SensorFusion.finalizeWithoutGps()` or let `totalDistanceMeters` include pending distance at finish),
  * no map, no splits based on GPS (splits by time or by step-count distance instead),
  * auto-pause uses step-derived movement only.
* `currentMovementState()` already distinguishes RUN/WALK/STATIONARY — reuse.

### Data
* `RunEntity.activityType: String` column (migration 6→7 or bundle with 5→6), default `OUTDOOR_RUN`.
* `GpsEntity` rows may be empty for indoor runs — DAO queries must handle empty lists (they already do in most places; audit `RunDetailActivity`, `StatisticsActivity` for empty-GPS crashes).

### UI
* `MainActivity` control bar: "Indoor mode" toggle (or activity-type chooser) visible while idle; when indoor, Start does NOT request location permission.
* If the user starts outdoor without permission, keep the existing permission launcher.

### Settings
* `defaultActivityType` (choice: outdoor / treadmill / elliptical / weight room / stopwatch).
* `indoorStrideLengthMeters` slider (default 0.75 m, step 0.05) — overrides stride for indoor modes.

### Tests
* Robolectric: starting a run in indoor mode never calls `locationManager.requestLocationUpdates`.
* JVM: distance accumulation from step events only.

### Done
* A treadmill run can be started, tracked, and saved with zero GPS fixes and no location permission granted.

---

## 3. Category 3 — Hardware & Sensor Integration (3.1 Music app integration)

**Goal:** Control the user's music (Spotify, Apple Music, or any media-session app) from the tracking UI without developer accounts or stored credentials.

### Domain
* Pure `MediaCommand` enum { PLAY, PAUSE, NEXT, PREVIOUS }; thin wrapper around Android `MediaControllerCompat`/`MediaBrowserCompat` transport controls. No network, no API keys, no tokens stored.

### UI
* During a run, add a music row to the control bar: play/pause + skip (shown only when a media session is active).
* Settings toggle "Music controls" (default off).
* Graceful degradation: if no media session exists, hide controls silently.

### Permissions
* None new. Media session control via the system API needs no special manifest permission.

### Tests
* Robolectric: button clicks post the right transport control; no session → no crash.

### Done
* Play/pause/skip works from the run screen while Spotify or Apple Music is the active media app; nothing is sent to any network service.

---

## 4. Category 4 — Goal Setting & Progress (4.1 Custom goals)

**Goal:** Weekly/monthly/annual distance/time/segment goals (Strava style) plus distance/pace/race goals (Runkeeper style), with progress tracking.

Note: section 1 (1.1 Daily/race targets) covers per-activity targets; this section covers recurring period goals.

### Domain
* `Goal` data class: `id, kind: DISTANCE | TIME | PACE | RACE, period: WEEKLY | MONTHLY | YEARLY | RACE, targetValue, startMs, endMs, completed, completedAtMs`.
* `GoalEngine.progress(goal, runsInPeriod): Progress` — cumulative distance/time/best pace within the window; completion rule per kind.
* Rolling windows computed with `Calendar` (UTC) like `StatisticsEngine.rangeBounds`.

### Data
* Room entity `GoalEntity` (table `goals`) + `GoalDao`; migration adds the table.
* Progress is computed at read time (no denormalized cache) — runs are immutable, so this is always correct.

### UI
* `GoalsActivity`: list with progress bars + "% to goal"; FAB to create a goal (kind, value, period).
* `StatisticsActivity` shows active goals in its overview.

### Settings
* `defaultGoalKind`, `defaultGoalValue` sliders.

### Tests
* JVM: weekly rollover boundaries, completion exactly at target, progress past target capped at 100%.

### Done
* User can set a weekly distance goal, see it fill as runs are saved, and get completion state.

---

## 5. Category 5 — Analytics & Insights

### 5.1 Monthly/cumulative statistics comparison — PRESENT (verify)

`StatisticsActivity` already renders "vs previous period" with deltas for distance, runs, time, pace/speed across `LAST_7/30/90/365_DAYS`, `CURRENT_WEEK/MONTH/YEAR`, `PREVIOUS_YEAR`.

* Done criteria: add unit tests for `previousWindowTotals` boundary months (leap years, month-length differences) if missing; no code change required.

### 5.2 Fitness & Freshness

**Goal:** Banister/TRIMP-style model: fitness = decaying training-load average; fatigue = shorter-decay average; freshness = fitness − fatigue. Helps the user avoid overtraining.

### Domain
* Pure `FitnessFreshnessCalculator`:
  * `trainingLoad(run) = durationSeconds × intensityFactor` where intensity = run average pace vs user's configured threshold pace (from `runningSpeedThresholdMps` or a new `thresholdPace` setting).
  * `fitness = sum(load × exp(−days / fitnessDecayDays))`, `fatigue = sum(load × exp(−days / fatigueDecayDays))`, defaults 42 days / 7 days.
  * Returns series over the last N days for charting.

### Data
* No new persistence; computed from `RunEntity` list at read time.

### UI
* `StatisticsActivity`: new chart (fitness/fatigue/freshness lines over 90 days) via `BarChartView` or a new line chart view; simplest: reuse `BarChartView` for one series at a time with a spinner to pick the series.

### Settings
* `fitnessDecayDays`, `fatigueDecayDays` sliders (defaults 42 / 7).

### Tests
* JVM: decay math, freshness sign after rest vs after hard week.

### Done
* Three-line series visible in statistics; values recomputed from run history only.

### 5.3 Grade Adjusted Pace (GAP)

**Goal:** Equivalent flat-ground pace for hilly terrain.

### Domain
* Pure `GradeAdjustedPaceCalculator.gapPace(observedPaceSecPerKm, gradePercent, coefficient)`:
  * `gapPace = observedPace / (1 + coefficient × grade)` — coefficient default ~10.0 per 100% grade (tunable); clamp grade to [-15, +15].
* Run-level grade from `elevationGainMeters / elevationLossMeters` already stored on `RunEntity` (no per-point GPS altitude needed, avoiding noisy GPS elevation).

### UI
* Run summary dialog (`MainActivity.showRunSummary`) and `RunDetailActivity` show "GAP pace" next to average pace.

### Settings
* `gapCoefficient` slider (default 10.0, range 1–30).

### Tests
* JVM: flat grade → GAP == observed; uphill → slower GAP pace number; downhill → faster; clamping.

### Done
* GAP pace shown per run; computed from stored elevation deltas only.

### 5.4 Pace zone analysis

**Goal:** Time spent in pace zones (Zone 1–5) per run and over periods.

### Domain
* Pure `PaceZoneCalculator`:
  * Zones defined as percentages of threshold pace (user-configurable; defaults Z1 <75%, Z2 75–85%, Z3 85–95%, Z4 95–105%, Z5 >105% of threshold pace — slower pace number = easier effort).
  * Input: list of GPS speed samples (m/s) with durations; output: seconds per zone.
* Use `GpsEntity.speedMetersPerSecond` samples already stored per fix.

### Data
* No new table; optional `PaceZoneSnapshot` cache table if computation proves expensive on long runs (defer unless needed).

### UI
* `RunDetailActivity`: zone breakdown block (minutes + % per zone).
* `StatisticsActivity`: aggregate zone distribution for the selected period.

### Settings
* Five zone-boundary sliders (percentages of threshold pace).

### Tests
* JVM: boundary inclusion/exclusion, empty sample list → all zeros.

### Done
* Per-run zone minutes displayed; sums to total moving time.

### 5.5 Lap data analysis

**Goal:** Lap breakdowns — manual laps (button press) plus auto-laps at a configured distance.

### Domain
* New entity `LapEntity` (table `laps`): `runId, lapNumber, startTimestamp, endTimestamp, distanceMeters, durationSeconds, avgPace, avgSpeed, isManual`.
* `TrackingService`:
  * `ACTION_LAP` → record manual lap at current fix.
  * Auto-lap: when fused distance crosses the next multiple of `splitLengthMeters`, close a lap automatically.
* `SplitCalculator` already computes fixed-length splits — laps are a separate concept (manual marks are time/distance-anchored, not purely distance-fixed); keep both.

### Data
* `LapDao`; migration adds `laps` table.

### UI
* Control bar gains a "Lap" button while running (next to Mark).
* `RunDetailActivity`: lap list (lap #, distance, time, pace, manual/auto flag).

### Settings
* `autoLapEnabled` switch; `autoLapDistanceMeters` slider (default = split length).

### Tests
* Robolectric: lap recorded at button press; auto-lap at distance multiples; lap sums ≈ run totals.

### Done
* Manual + auto laps visible in run detail; lap pace/times correct.

### 5.6 Matched Activities

**Goal:** Benchmark a run against past runs on the same or similar route.

### Domain
* Pure `RouteFingerprint`: simplify a GPS polyline (Douglas-Peucker or fixed-step sampling), quantize lat/lng to a grid, hash to a route id.
* `RouteMatcher.bestMatch(newRunPoints, historyRunsWithPoints): MatchedRoute?` — returns the previous run with the closest fingerprint + delta (time/distance/pace vs that past run).
* Computed on demand at run finish; cache result in a `routeMatch` column or compute lazily in `RunDetailActivity`.

### Data
* Optional `RouteEntity` (saved routes, see 6.1) — matched activities can work without saved routes by fingerprinting history runs directly; no new table required for v1.

### UI
* `RunDetailActivity`: "Matched activities" section listing previous runs on the same route with pace/distance deltas (Strava-style "you were X% faster than your last run here").

### Tests
* JVM: identical polyline → exact match; jittered points → still match; totally different route → null.

### Done
* After finishing a run on a previously-run route, detail shows prior attempts and deltas.

### 5.7 Personal bests / milestone notifications

**Goal:** Notify when a new PR is set; milestone notifications (first run, 100 km total, etc.).

### Domain
* `MilestoneChecker` pure functions over `Totals` + PR cache: first run, first 5/10/21.1/42.2 km, 100 km cumulative, etc.

### UI
* `finishRun()` posts a notification (existing channel `tracking_service_channel` or new `milestones` channel) when a PR distance is beaten.
* Milestones shown in `StatisticsActivity` PR block.

### Settings
* `milestoneNotificationsEnabled` switch (default on).

### Tests
* JVM: PR detection thresholds; notification payload contains run id + distance.

### Done
* New PR at run finish → notification; milestones listed in statistics.

---

## 6. Category 6 — Mapping & Routes

### 6.1 Route creation (draw your own routes)

**Goal:** Draw a route on the map, save it, and optionally navigate along it during a run (off-route alert).

### Domain
* `Route` data class: `id, name, geometry (list of LatLng), createdAt, color`.
* `RouteDeviationChecker`: given current fix and route polyline, compute distance to nearest route segment; `isOffRoute(distance > threshold)`.

### Data
* Room entity `RouteEntity` (table `routes`) + `RouteDao`; migration adds table. Geometry stored as a JSON text column (kotlinx.serialization is available) or a child `RoutePointEntity` table — choose child table for queryability (lat/lng/sequence).

### UI
* New `RouteActivity`: MapLibre in draw mode (tap to add points, draw polyline, save route).
* `MainActivity`: "Follow route" picker while idle; during a run, off-route check each fix → status text "Off route" + notification.

### Settings
* `offRouteThresholdMeters` slider (default 50 m).

### Tests
* JVM: deviation checker returns true/false at known distances; empty route → never off-route.

### Done
* Route drawn, saved, followed; off-route alert fires.

### 6.2 Suggested routes (personalized recommendations)

**Goal:** Suggest out-and-back or loop routes near recent start points, at user-familiar distances.

### Domain
* Pure `RouteSuggester`: cluster recent run start points; for each cluster, propose distances from the user's `prDistanceKmList` or recent run distances; generate waypoints by extending the most common heading.
* No network; purely from local history.

### UI
* `StatisticsActivity` or home card: "Suggested routes" list; tap to open in `RouteActivity` and start.

### Tests
* JVM: suggestions respect max distance, use actual start points, deterministic output for same input.

### Done
* At least one suggestion appears after 3+ runs with varied start points.

### 6.3 Offline route maps (download routes for offline use)

**Goal:** Download map tiles for an area so the route map works without network.

### Domain
* Thin wrapper over MapLibre's offline manager: `OfflineMapManager.downloadRegion(region, styleUrl)`, list regions, delete region.
* MapLibre android-sdk 13.8.0 supports offline regions (`offlineManager`).

### Data
* `OfflineRegionEntity` (name, bounds, state, bytes, progress) + DAO; migration adds table.

### UI
* `OfflineMapsActivity`: list downloaded regions, download new region (draw bounds on map), delete.

### Permissions
* Storage access for the offline database (app-private, no new manifest permission needed for internal storage).

### Tests
* Robolectric: manager methods delegate to MapLibre; state transitions downloading → complete.

### Done
* Route map renders from tiles downloaded earlier, airplane mode.

### 6.4 Personal heatmaps

**Goal:** Visualize ground covered across all runs.

### Domain
* Pure `HeatmapGrid`: bin all GPS points from history into lat/lng cells, count per cell, normalize to intensity [0,1].

### UI
* `HeatmapActivity`: MapLibre with circle layer colored by intensity (or heatmap layer if the MapLibre version supports it); toggle on/off.

### Data
* Read `GpsEntity` across runs; no new table.

### Tests
* JVM: grid counts, intensity normalization, empty data → empty grid.

### Done
* Heatmap overlay shows where the user runs most; on-device only.

---

## 7. Category 7 — Safety & Context

### 7.1 Weather during activity

**Goal:** Show weather at run start/end (Strava Weather Kit style).

Constraint: `INTERNET` permission was removed for fully offline operation. Options:
* (Recommended) Add `INTERNET` back but gate all network use behind a settings switch `weatherEnabled` (default off); code only calls the weather endpoint when the switch is on. Manifest permission is static; the runtime gate keeps behavior offline-by-default.
* Source: `open-meteo.com` (no API key, no login, no tracking) — one request at run start (nearest forecast by lat/lng) and one at finish; temperature + condition shown in run summary.
* If the user prefers zero network, defer this item entirely.

### Domain
* Pure `WeatherSummary` parser for the open-meteo JSON response.
* Network helper in data layer (OKHttp is not a dependency — add `com.squareup.okhttp3:okhttp` or use `HttpURLConnection`; keep it minimal).

### UI
* Settings: "Show weather during activity" switch; when on, a weather line appears in `showRunSummary` and `RunDetailActivity`.

### Tests
* JVM: parser handles valid + malformed responses; network layer unit-tested with MockWebServer (add `com.squareup.okhttp3:mockwebserver` test dep) — or skip network tests and only test parsing.

### Done
* Temperature/condition shown per run when enabled; no network traffic when disabled.

### 7.2 Live location sharing with safety contacts (Beacon-style, safety not social)

**Goal:** Share live location with trusted contacts; no server, no social graph.

### Domain
* `SafetyContact` data class: `id, name, phone, email`.
* `LiveShareSession`: generates a shareable session id; during a run, periodic location snapshots are written to an app-private file; the user shares the file or a maps link via Android share sheet (SMS/message/email). No push server — "live" = the contact opens the latest shared link.

### Data
* Room entity `SafetyContactEntity` (table `safety_contacts`) + `SafetyContactDao`; migration adds table.

### UI
* `SafetyContactsActivity`: add/edit/delete contacts.
* Control bar while running: "Share location" → share sheet pre-filled with current lat/lng + maps link + contact picker.

### Tests
* JVM: contact CRUD; link formatting.

### Done
* User can send current location to a saved contact from the run screen; nothing leaves the device except via the user's chosen share app.

---

## 8. Category 8 — Other

### 8.1 Post-run feel/rating (smiley-to-sad scale)

**Goal:** After finishing, ask "How did you feel?" 1–5 scale; store with the run.

### Domain
* `RunEntity.feelRating: Int?` column (nullable, 1–5); migration adds column default null.
* No logic beyond validation (1–5).

### UI
* After `finishRun()`, before the save dialog, show a 5-button smiley row (😄…😢); result stored on the run.
* Settings switch "Ask for run feel" (default on); `RunDetailActivity` shows the rating.

### Tests
* Robolectric: dialog records rating; cancel leaves null.

### Done
* Feel rating persisted per run and visible in detail.

### 8.2 Camera/photo capture during runs

**Goal:** Take a photo mid-run; attach to the run with a timestamp.

### Domain
* `RunPhotoEntity` (table `run_photos`): `runId, filePath, timestampMs, caption?`.
* Photos stored in app-private external files dir (`getExternalFilesDir` → `photos/`).

### UI
* Control bar gains a camera button while running → `ActivityResultContracts.TakePicture` (no `CAMERA` permission needed on modern Android when using the system camera via contract; confirm for targetSdk 35).
* `RunDetailActivity`: photo thumbnail gallery for the run.

### Settings
* `photosDuringRunEnabled` switch (default off).

### Tests
* Robolectric: intent contract wiring; photo row inserted after capture.

### Done
* Photo taken during a run appears in that run's detail screen.

### 8.3 Custom app icons — iOS-only

Not applicable: this is an Android app (minSdk 33, targetSdk 35). The adaptive/mipmap launcher icon is set in `AndroidManifest.xml` + `res/mipmap-*`. Document as out of scope; if the user wants icon choice on Android, that requires an alternative-alias mechanism not supported by the launcher — flag it as a product decision, not a dev task.

---

## 9. Cross-cutting changes

### `TrackingPreferences.kt`
Add (each with clamped getter + slider in `SettingsActivity`):
* `defaultActivityType`, `indoorStrideLengthMeters`
* `defaultTargetKind`, `defaultTargetValue`
* `defaultGoalKind`, `defaultGoalValue`
* `fitnessDecayDays`, `fatigueDecayDays`
* `gapCoefficient`
* pace zone boundaries ×5 (percent)
* `autoLapEnabled`, `autoLapDistanceMeters`
* `milestoneNotificationsEnabled`
* `offRouteThresholdMeters`
* `weatherEnabled`
* `photosDuringRunEnabled`
* `askRunFeelEnabled`

Keep every getter range-clamped (`coerceIn`) so a bad preference value cannot break the engine (existing pattern).

### Room schema
Migrations 5→6 and 6→7 (or combine) add: `targets`, `goals`, `laps`, `routes` + `route_points`, `safety_contacts`, `run_photos` tables; columns `RunEntity.activityType`, `RunEntity.feelRating`. Keep data-preserving `ALTER TABLE ... ADD COLUMN ... DEFAULT`; never use `fallbackToDestructiveMigration` for these.

### Permissions
* `android.permission.INTERNET` — add ONLY if 7.1 weather is implemented, gated by `weatherEnabled`.
* Camera: use `TakePicture` contract (no manifest permission on targetSdk 35 when delegating to system camera).
* Location: unchanged; indoor mode skips the permission flow entirely.

### Settings page
Every new numeric value → `slider(...)`; every switch → `switch(...)`; every choice → `choice(...)`. Add a new section per concern area (Indoor / Goals / Fitness & Freshness / Pace Zones / Laps / Routes / Safety / Media). Keep the search filter working (it matches section titles and control labels).

### Testing
* Domain classes (TargetTracker, GoalEngine, FitnessFreshnessCalculator, GAP, PaceZoneCalculator, RouteFingerprint, RouteSuggester, HeatmapGrid, DeviationChecker, MilestoneChecker, WeatherSummary parser) → plain JVM unit tests, no Robolectric needed.
* Android-glue (TrackingService indoor branch, RouteActivity map, camera contract, notifications) → Robolectric tests.
* Coverage gate: keep JaCoCo; aim to lift the current 17.4% toward 95% as new tested code lands (new code must be tested at ≥95% line coverage).

---

## 10. Execution order (phases)

| Phase | Items | Rationale |
|-------|-------|-----------|
| 0 | Schema/settings groundwork: migrations 5→7, `TrackingPreferences` additions, `SettingsActivity` sections | Everything downstream persists something or reads a setting |
| 1 | 2.1 Indoor/stopwatch mode + activity types | Reuses existing SensorFusion; no new deps; unlocks non-GPS tracking |
| 2 | 1.1 Daily/race targets + 4.1 Custom goals | Pure domain + Room tables; shared progress UI |
| 3 | 5.2 Fitness & Freshness, 5.3 GAP, 5.4 Pace zones | Pure domain calculators; read-only UI additions |
| 4 | 5.5 Lap data analysis + 5.7 PR/milestone notifications | Small Service changes + notification channel |
| 5 | 5.6 Matched Activities + 6.1 Route creation | MapLibre work; depends on geometry storage |
| 6 | 6.2 Suggested routes + 6.4 Personal heatmaps | Pure domain over history + map UI |
| 7 | 6.3 Offline route maps | MapLibre offline manager; largest integration |
| 8 | 3.1 Music integration | Media session wrapper; UI-only |
| 9 | 7.1 Weather + 7.2 Safety contacts + live sharing | Network permission decision + contacts Room table |
| 10 | 8.1 Post-run feel + 8.2 Camera capture | Finish-run dialog + camera contract |
| — | 8.3 Custom app icons | Documented as iOS-only / out of scope |

Commit after each phase (project rule: commit after each implemented point).

---

## 11. Done criteria for the whole plan

* Every features-missing item has a plan section above; implemented items are exercised by real tests (not stubs).
* No hardcoded value escapes Settings: any new constant in domain/tracking code has a slider/choice in `SettingsActivity` and a clamped getter in `TrackingPreferences`.
* `assembleDebug` and `testDebugUnitTest` pass after each phase; coverage report regenerated.
* No network access unless `weatherEnabled` is on; no social features; all data remains on-device.
