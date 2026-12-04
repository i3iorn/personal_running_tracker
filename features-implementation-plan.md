# Implementation Plan — personal_running_tracker

Source: `features-missing.txt` (19 items in 8 categories).
Scope: everything listed there that is not already implemented, plus what already exists that satisfies part of an item.

Project conventions to obey (from PLAN.md, TrackingPreferences.kt, SettingsActivity.kt):

* Privacy-first / offline-first: all data stays on-device, no social features, minimal permissions.
* Every hardcoded numeric value becomes a step-snapped Settings slider (default = mid-range), mirrored in `TrackingPreferences` with a clamped getter, and `SettingsActivity` is kept in sync whenever code adds a value.
* Pure, deterministic domain logic (StatisticsEngine pattern) so it is unit-testable without Robolectric; Android glue stays thin.
* Room schema stays monotonic with data-preserving migrations (current version 7); no destructive fallback for new tables/columns.
* UI: View + view binding (no Jetpack Compose in this module), MapLibre android-sdk 13.8.0 for maps.
* Tests: domain unit tests run on JVM; Robolectric pinned SDK 35 for UI/data; target coverage 95%+.
* No `eval`/`exec`/pickle/weak randomness — N/A for Kotlin; no hardcoded secrets, no network unless explicitly gated behind a user setting.

---

## Completed (as of 2026-12-04)

### Phase 0 — Schema & Settings Groundwork
- Room migrations 5→6→7 with 8 new tables: targets, goals, laps, routes, route_points, safety_contacts, run_photos
- New columns on runs: activityType (default OUTDOOR_RUN), feelRating (nullable)
- TrackingPreferences additions with clamped getters:
  - indoorStrideLengthMeters (0.1–2.0m, default 0.75)
  - autoLapEnabled, autoLapDistanceMeters (100–10,000m)
  - gapCoefficient (1.0–30.0, default 10.0)
  - fitnessDecayDays (7–365, default 42), fatigueDecayDays (1–90, default 7)
- SettingsActivity sections for: Indoor, Laps & Auto-lap, Grade Adjusted Pace, Fitness & Freshness
- Unit tests for new preferences (clamping, defaults)

### Domain (Pure JVM, tested)
- TargetTracker — progress toward DISTANCE/PACE/DURATION/RACE targets
- GoalEngine — recurring WEEKLY/MONTHLY/YEARLY/RACE goal progress
- GradeAdjustedPaceCalculator — gapPace(observedPace, elevationGain, elevationLoss, distance, coefficient) with ±15% grade clamp
- RunRecordExtensions.averagePaceSecondsPerKm
- Unit tests: 9 GAP tests + preference tests

### Data Model (Room, version 8)
- Entities/DAOs: Target, Goal, Lap, Route, RoutePoint, SafetyContact, RunPhoto, OfflineRegion
- Migration 5→6 creates all Phase 0 tables; migration 7→8 adds `offline_regions`
- ActivityType enum (OUTDOOR_RUN, TREADMILL, ELLIPTICAL, WEIGHT_ROOM, STOPWATCH)

### Phase 5 — Routes & Matched Activities (5.6, 6.1)
- `RouteActivity` MapLibre draw mode: tap to add points, undo/clear, polyline + point overlay, saved-route picker, save/update, and "Follow" selection
- `RouteDeviationChecker` pure point-to-segment off-route distance check
- `TrackingService` loads the followed route on start, checks each fix with GPS-accuracy gating, posts a `route_alerts_channel` notification on the first off-route fix, and clears it on return/finish
- `RouteFingerprint` distance-resampled GPS polyline fingerprint
- `RouteMatcher` shape matching (forward and reversed) with length-ratio and sampled-distance tolerances
- `RunDetailActivity` "Matched activities" section with prior same-route runs, pace delta and distance delta
- Settings: `offRouteThresholdMeters` (10–200 m, default 50), `routeMatchToleranceMeters` (10–200 m, default 75), `activeRouteId`
- Unit tests: fingerprint resampling, forward/reversed matching, tolerance/length filtering, delta signs, off-route segment geometry, preference clamping

### Phase 6 — Suggested Routes & Heatmaps (6.2, 6.4)
- `RouteSuggester` pure domain: clusters recent run start points by a configurable radius, computes average/common distance and circular-mean heading, and picks a representative run
- `HeatmapGridBuilder` pure domain: bins valid GPS fixes into metre-sized lat/lng cells, normalizes counts to [0, 1], and caps the overlay cell count
- `SuggestedRoutesActivity` lists start clusters with run count, usual distance, heading and last date; creating one saves a route from the representative run and opens it in `RouteActivity`
- `HeatmapActivity` MapLibre circle overlay whose radius/opacity scale with per-cell intensity and auto-fits the populated area
- Statistics screen "Open personal heatmap" shortcut
- Settings: suggestion history window (7–365 days, default 90), start cluster radius (50–1000 m, default 300), heatmap cell size (25–500 m, default 100)
- Unit tests: clustering/radius, distance buckets, representative selection, heading/circular mean/compass labels, grid grouping/normalization/cell cap/invalid points, preference clamping

### Phase 7 — Offline Maps (6.3)
- `OfflineMapBounds` pure domain helper: corner normalization, validation, and slippy-map tile-count estimation
- `OfflineMapManager` coroutine wrapper around MapLibre `OfflineManager` (create, list, status, delete, observe)
- `OfflineRegionEntity` + `OfflineRegionDao`; `MIGRATION_7_8` creates `offline_regions` without touching run history
- `OfflineMapsActivity`: tap two corners on the map, adjust min/max zoom, see estimated tile count and size, download the region, and manage/delete saved regions with live progress
- Main screen "Offline" shortcut; manifest declares `INTERNET` and `ACCESS_NETWORK_STATE` only for optional map tiles/downloads (recording remains offline)
- Unit tests: bounds normalization, invalid boxes, world/zoom tile counts, zoom clamping

---

## Remaining Work

### Phase 1 — Indoor/Stopwatch Mode (2.1)
**Goal:** Track treadmill, elliptical, weight room, or stopwatch activity without GPS.
- TrackingService indoor branch: when `activityType != OUTDOOR_RUN`
  - Skip `startLocationUpdates` entirely (no `ACCESS_FINE_LOCATION` usage)
  - Distance from step counter × `indoorStrideLengthMeters` via `SensorFusion`
  - No map, no GPS splits (splits by time or step-count distance)
  - Auto-pause uses step-derived movement only
- MainActivity control bar: "Indoor mode" toggle/chooser visible while idle
- Start indoor run without requesting location permission

### Phase 2 — Targets & Goals UI (1.1, 4.1)
**Goal:** User-facing CRUD for targets and goals with progress tracking.
- TargetsActivity: list with progress bars; FAB to create/edit (kind picker, value, period)
- GoalsActivity: list with progress bars + "% to goal"; FAB to create
- Surface progress in StatisticsActivity and optionally MainActivity control bar
- Settings: defaultTargetKind, defaultTargetValue sliders (already in prefs, need UI)

### Phase 3 — Analytics Domain (5.2, 5.4)
**Goal:** Pure domain calculators for fitness/freshness and pace zones.
- FitnessFreshnessCalculator — Banister model: fitness, fatigue, freshness = fitness - fatigue
  - TSS from HR zones (if HR data) or pace zones (VDOT approximation)
  - Configurable half-lives from fitnessDecayDays/fatigueDecayDays
- PaceZoneCalculator — 5 zones as % of threshold pace
  - Input: GpsEntity.speedMetersPerSecond samples
  - Output: seconds per zone per run; aggregates for period
- JVM unit tests for both (≥95% coverage)

### Phase 4 — Lap Analysis & Notifications (5.5, 5.7)
**Goal:** Manual + auto laps, PR/milestone notifications.
- TrackingService: ACTION_LAP for manual lap; auto-lap at splitLengthMeters multiples
- RunDetailActivity: lap list (lap #, distance, time, pace, manual/auto flag)
- Control bar: "Lap" button while running
- MilestoneChecker — first run, distance milestones (5k, 10k, 21.1k, 42.2k, 100k total)
- Notification channel `milestones`; posts on PR/milestone at finishRun()
- Settings: milestoneNotificationsEnabled switch

### Phase 8 — Music Integration (3.1)
**Goal:** Media session controls from run screen.
- MediaCommand enum + thin wrapper around MediaControllerCompat
- Control bar row: play/pause/skip (shown only when media session active)
- Settings: "Music controls" toggle (default off)
- Graceful degradation: no session → hide silently

### Phase 9 — Safety & Weather (7.1, 7.2)
**Goal:** Weather at run start/end; live location sharing with contacts.
- weatherEnabled switch in Settings (default off) — gates INTERNET permission
- WeatherSummary parser for open-meteo.com (no API key)
- SafetyContactsActivity: CRUD contacts (name, phone, email)
- Control bar while running: "Share location" → Android share sheet with lat/lng + maps link
- SafetyContactEntity/SafetyContactDao already exist

### Phase 10 — Post-run Experience (8.1, 8.2)
**Goal:** Feel rating + photo capture after/before/during run.
- RunEntity.feelRating column exists (nullable 1–5)
- After finishRun(): 5-button smiley row (😄…😢), result stored on run
- Settings: askRunFeelEnabled switch (default on)
- RunPhotoEntity/RunPhotoDao exist
- Camera button during run → ActivityResultContracts.TakePicture
- RunDetailActivity: photo thumbnail gallery
- Settings: photosDuringRunEnabled switch

---

## Cross-cutting (Settings)

Remaining TrackingPreferences + SettingsActivity sliders/switches to add:
- weatherEnabled (switch, default false) → gates INTERNET permission
- photosDuringRunEnabled (switch, default false)
- askRunFeelEnabled (switch, default true)
- batteryBenchmarkEnabled (switch)
- degradedGpsThresholdMeters (slider, 5–50m)
- ratingExcellentMeters, ratingGoodMeters, ratingFairMeters (sliders)
- defaultTargetKind, defaultTargetValue
- defaultGoalKind, defaultGoalValue
- milestoneNotificationsEnabled (switch, default true)
- Pace zone boundaries ×5 (percent of threshold pace)

---

## Room Migrations (version 8+)

Future migrations (8, 9, ...) for:
- offline_regions table (Phase 7)
- Any column additions on existing tables (e.g., RunEntity columns for pace zones if cached)

---


## Testing

- Domain classes → plain JVM unit tests (no Robolectric)
- Android glue (TrackingService, RouteActivity, camera contract, notifications) → Robolectric
- Coverage: new code must be tested at ≥95% line coverage; JaCoCo report regenerated after each phase


## Permissions

- android.permission.INTERNET — add ONLY if 7.1 weather is implemented, gated by weatherEnabled
- Camera: TakePicture contract (no manifest permission on targetSdk 35)
- Location: unchanged; indoor mode skips permission flow entirely
- No new permissions for other features


## Execution Order

| Phase | Items | Rationale |
|-------|-------|-----------|
| 1 | 2.1 Indoor/stopwatch + TrackingService integration | Reuses SensorFusion; unlocks non-GPS tracking |
| 2 | 1.1 Targets + 4.1 Goals UI | Pure domain + Room tables done; shared progress UI |
| 3 | 5.2 Fitness/Freshness, 5.4 Pace zones | Pure domain calculators; read-only UI additions |
| 4 | 5.5 Lap analysis + 5.7 PR/milestone notifications | Small Service changes + notification channel |
| 5 | 5.6 Matched Activities + 6.1 Route creation | MapLibre work; depends on geometry storage |
| 6 | 6.2 Suggested routes + 6.4 Heatmaps | Pure domain over history + map UI |
| 7 | 6.3 Offline route maps | MapLibre offline manager; largest integration |
| 8 | 3.1 Music integration | Media session wrapper; UI-only |
| 9 | 7.1 Weather + 7.2 Safety contacts | Network permission decision + contacts Room table |
| 10 | 8.1 Post-run feel + 8.2 Camera capture | Finish-run dialog + camera contract |

Commit after each phase (project rule: commit after each implemented point).
