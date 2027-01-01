# Implementation Plan — personal_running_tracker

Source: `features-missing.txt` (19 items in 8 categories).
Scope: everything listed there that is not already implemented, plus what already exists that satisfies part of an item.

Project conventions to obey (from TrackingPreferences.kt, SettingsActivity.kt):

* Privacy-first / offline-first: all data stays on-device, no social features, minimal permissions.
* Every hardcoded numeric value becomes a step-snapped Settings slider (default = mid-range), mirrored in `TrackingPreferences` with a clamped getter, and `SettingsActivity` is kept in sync whenever code adds a value.
* Pure, deterministic domain logic (StatisticsEngine pattern) so it is unit-testable without Robolectric; Android glue stays thin.
* Room schema stays monotonic with data-preserving migrations (current version 9); no destructive fallback for new tables/columns.
* UI: View + view binding (no Jetpack Compose in this module), MapLibre android-sdk 13.8.0 for maps.
* Tests: domain unit tests run on JVM; Robolectric pinned SDK 35 for UI/data; target coverage 95%+.
* No `eval`/`exec`/pickle/weak randomness — N/A for Kotlin; no hardcoded secrets, no network unless explicitly gated behind a user setting.

---

## Completed (as of 2026-12-04)

### UX/UI polish (2026-12-25)
- Applied the shared app-lock gate to targets, goals, laps, safety contacts, routes, offline maps, suggested routes, and heatmaps; fixed biometric re-lock state handling.
- Improved dark-theme contrast, settings validation and slider behavior, expert-search gating, accessible control labels, and non-dismissing form validation.
- Made main/run-detail layouts scroll safely, removed per-second live-region chatter, preserved unsaved map drafts, and added explicit target/goal delete actions.
- Aligned visible units, durations, chart labels, PR rows, and target/goal labels; added regression coverage for these flows.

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

### Phase 1 — Indoor/Stopwatch Mode (2.1)
- Outdoor and indoor/stopwatch branches use the selected activity type; indoor tracking never requests location.
- Indoor distance and movement are derived from per-run step counts and the configured stride, with pause-aware sensor counter rebasing.
- Activity recognition permission is requested for indoor modes; the foreground service uses the health type on Android 14+.
- Activity type and step counts survive interrupted-run restoration.

### Phase 2 — Targets & Goals UI (1.1, 4.1)
- Target and goal screens support create, edit, delete, progress bars, and completion percentages.
- Target periods are selectable; recurring and race goal progress is computed against run history.
- Statistics displays current target and goal progress. Default kind/value settings feed new items.

### Phase 3 — Analytics Domain (5.2, 5.4)
- Banister-style fitness/fatigue/freshness metrics are integrated into Statistics using configurable decay periods.
- Pace-zone time is aggregated from GPS speed samples and boundaries are configurable in Settings.
- Positioning reliability pass: fine-accuracy GPS criteria, profile-aware fix interval/distance defaults, outdoor accuracy and implied-speed gates (any gap length), consistent smoothed-track distance and splits, outdoor moving-time accounting, and pace fallback to step cadence when GPS accuracy is poor.

### Phase 4 — Lap Analysis & Notifications (5.5, 5.7)
- Dedicated Lap action records manual laps; marker events remain separate; enabled auto-laps split at distance thresholds.
- Lap history shows per-lap distance, pace, elapsed time, and manual/automatic type.
- First-run and lifetime distance milestones notify on finish when enabled.

### Domain (Pure JVM, tested)
- TargetTracker — progress toward DISTANCE/PACE/DURATION/RACE targets
- GoalEngine — recurring WEEKLY/MONTHLY/YEARLY/RACE goal progress
- GradeAdjustedPaceCalculator — gapPace(observedPace, elevationGain, elevationLoss, distance, coefficient) with ±15% grade clamp
- RunRecordExtensions.averagePaceSecondsPerKm
- Unit tests: 9 GAP tests + preference tests

### Data Model (Room, version 9)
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

### Phase 8 — Music Integration (3.1)
- `MediaCommand` and `MediaControlsVisibility` keep transport selection and visibility rules deterministic and unit-testable
- `MusicController` wraps `MediaSessionManager` and `MediaControllerCompat`, marshals callbacks to the main thread, and releases active-session/controller listeners when stopped or access is revoked
- Main run screen shows previous/play-pause/next only while a run is active, music controls are enabled, and an active media session is available
- Settings includes an opt-in "Music controls" switch (default off) and a shortcut to Android notification-access settings
- A notification-listener service declaration gates active media-session access; notification contents are not read or stored
- Missing notification access or media sessions degrades to a hidden row without affecting tracking
- Unit tests cover transport selection, visibility gates, notification-access detection, and the no-session path

### Phase 9 — Safety & Weather (7.1, 7.2)
- Weather requests are opt-in and use Open-Meteo current conditions at the first outdoor GPS fix and at run finish.
- Start/end summaries are stored with run history; the start summary also survives interrupted-run recovery.
- Safety contacts support create, edit, and delete on-device.
- The run screen offers live-coordinate sharing through a contact composer or Android share sheet; messages are never sent automatically.
- Unit tests cover weather JSON parsing, malformed responses, and common WMO codes.

### Phase 10 — Post-run Experience (8.1, 8.2)
- The run summary asks for an optional 1–5 smiley rating when enabled and stores it on the run.
- A camera button is shown during active runs when photo capture is enabled; captures go to private app storage through `TakePicture` and are associated with the active run.
- Run detail shows a scrollable thumbnail gallery with a larger preview when tapped.
- Discarding a run removes its captured photos; camera access uses Android's camera app without requesting a camera permission.
- Unit tests cover feel-rating conversion and CSV export.

---

## Cross-cutting (Settings)

Remaining TrackingPreferences + SettingsActivity sliders/switches to add:
- batteryBenchmarkEnabled (switch)
- degradedGpsThresholdMeters (slider, 5–50m)
- ratingExcellentMeters, ratingGoodMeters, ratingFairMeters (sliders)
- default target and goal kind/value controls are implemented
- Pace zone boundaries (four boundaries for five configurable zones) are implemented

---

## Room Migrations (version 10+)

Migrations through version 10 preserve existing run history and active tracking state. Future schema changes must use monotonic migrations.

---


## Testing

- Domain classes → plain JVM unit tests (no Robolectric)
- Android glue (TrackingService, RouteActivity, camera contract, notifications) → Robolectric
- Phase 9 weather parser → Robolectric tests for valid, invalid, and common WMO condition codes
- Phase 10 data conversion and CSV tests cover persisted and exported feel ratings
- Coverage: new code must be tested at ≥95% line coverage; JaCoCo report regenerated after each phase


## Permissions

- Weather requests use the existing optional-map `INTERNET` permission and are made only when `weatherEnabled` is true; location coordinates are sent to Open-Meteo only for enabled outdoor runs.
- Camera: TakePicture contract (no manifest permission on targetSdk 35)
- `ACTIVITY_RECOGNITION` and `FOREGROUND_SERVICE_HEALTH` support indoor health-service tracking; outdoor location access is not requested for indoor runs.
- Safety sharing uses the Android share sheet or a prefilled SMS/email composer; the user reviews and sends each message.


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
