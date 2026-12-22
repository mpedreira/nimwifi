# nimWifi contributor guide

## Scope and product

This file applies to the whole repository.

nimWifi is a single-module Android application for on-site Wi-Fi surveys. A project owns one or more floors. Each floor has its own map, scale, Stop-and-Go points, Continuous routes, and positioned notes; export produces one Ekahau-compatible ESX archive for the complete project.

New projects are generated as a supported Ekahau subset. Imported projects use a different contract: keep the complete source archive immutable, index only UI geometry, and overlay nimWifi additions during export. Do not decode or regenerate imported Wi-Fi/spectrum measurements. Every untouched source entry must keep the same name and uncompressed bytes; JSON catalogues may be patched only when required for a local addition or supported edit.

## Current code map

- `ProjectHubActivity.kt`: launcher screen for new projects, ESX import, recent local projects, unreadable-workspace status, and confirmed whole-project deletion.
- `AppUpdate.kt`, `ApkInstaller.kt`, `UpdateFlow.kt`, `UpdateSettingsStore.kt`: the opt-in self-update from GitHub releases (start screen → Updates). Android-free part (`AppVersions`, `UpdateParser`, `UpdateHttp` with GitHub-only HTTPS hosts and checked redirects, `UpdateChecker`, `UpdatePolicy`): the release must carry `nimWifi-X.Y.Z[-debug].apk` and `SHA256SUMS` (docs/release-process.md); nothing is offered without a checksum. Rules: off by default; the setting lives only in `app_update` prefs (excluded from backups, never in the importable configuration); no auto check on metered networks, during a project operation or more than daily; the request carries nothing about the app or user; verify SHA-256, package, versionCode and signing certificate before the installer, which always lets Android ask the user. `-PselfUpdate=false` (`BuildConfig.SELF_UPDATE`) builds without it.
- `PointMover.kt`: Android-free moving of a point (long press and drag on the plan, `LongPressDragTracker`): all local scans, planned position and run positions of a `pointId` move together; imported (ESX) points never move; refused when busy, outside Stop-and-Go, or too close to another point; Undo via `PointMove`.
- `GpsFix.kt` and `LocationReader.kt`: the phone's position per scan and per route start/end (`ScanPoint.gps`, `ContinuousScanSession.gpsStart/gpsEnd`), read in the background from Android's own location providers (no Play Services); read only while the user has *Record GPS position* on (off by default, `SurveyGuideSettingsStore.recordGps`; `MainViewModel.gpsSource` answers null otherwise); written only to the results JSON (`scanPoints`, `site`), never to the ESX; a failed reading keeps its status and never a made-up position.
- `SelectFileActivity.kt` and `FileChoice.kt`: the page before every system file picker for a floor-plan image (new project, add floor) or an ESX / project copy: what to look for, then the picker, then the chosen file to confirm. Returns the file as the result's data. Texts live in `values*/strings.xml` (`select_file_*`, `select_*_tips`); `FileChoiceTest` checks they exist in both languages.
- `CreateProjectActivity.kt`: labelled new-project form for project name, first-floor name, and the selected floor-plan preview.
- `SurveyActivity.kt`: survey rendering and Android UI adapter. It owns PhotoView coordinate adaptation, dialogs, Wi-Fi result mapping, scan coroutine presentation, and project I/O coroutines, but not permission/settings or Activity Result registration.
- `SurveyAndroidCoordinator.kt`: all survey Activity Result contracts plus Wi-Fi permission, Wi-Fi panel, Location Services, scan-throttling, and Developer Options coordination.
- `FloorScalePolicy.kt`: confirmed-versus-assumed scale and whole-project export preflight. Null is uncalibrated; a valid value equal to the export fallback is still calibrated.
- `SurveyControlsPresenter.kt`: pure presentation mapping for Stop-and-Go and Continuous dock states.
- `SurveySummary.kt`: Android-free active-floor and complete-export count aggregation used by survey/export presentation.
- `ProjectRepository.kt`: schema-v3 multi-floor workspaces, schema-v1/v2 migration, immutable imported `base.esx`, recent metadata, atomic JSON persistence, map/media copies, orphan-media pruning, atomic whole-project deletion, and whole-project snapshots.
- `AppCacheMaintenance.kt`: scoped retention cleanup for recognized stale ESX import/export jobs and temporary camera captures; it must never traverse project workspaces or unrelated cache entries.
- `BoundedIO.kt`: shared byte-counted copies, bounded byte-array reads, and a decoder-facing limited input stream.
- `JsonFileIO.kt`: size-checked streaming Gson reads and writes for persisted survey snapshots.
- `EsxImportService.kt`: transactional ESX preparation and commit into a local project workspace.
- `EsxExportService.kt`: selects full generation for new/legacy projects or overlay export for schema-v3 imported projects.
- `EsxArchiveIO.kt`: the only raw ESX ZIP boundary: validated entry names/counts/sizes, bounded JSON preflight, payload extraction/copy, archive writing, and source compatibility inventory.
- `EsxArchiveOverlayWriter.kt`: generic-JSON catalogue append/patch and streaming merge of local additions over an immutable imported archive.
- `GeneratedEsxArchiveWriter.kt`: writes the complete supported-subset archive for a new/legacy local project without involving Android URI APIs.
- `EsxReportValidator.kt`: validates UUIDs and all cross-catalogue references before either generated or overlay output is written.
- `MainViewModel.kt`: immutable `StateFlow<SurveyScreenState>` and transitions for Stop-and-Go, Continuous, notes, calibration, project operations, and undo.
- `SurveyScreenState.kt`: Android-free screen state, mutually exclusive interaction states, pending scan request types, and project-operation types.
- `SurveyRuntimeSources.kt`: injectable millisecond clock and ID source used by deterministic survey logic.
- `WifiScanner.kt`: Activity-scoped suspend boundary around `WifiManager`; it owns one tokenized scan, receiver lifecycle, timeout, cancellation, Wi-Fi state changes, and terminal outcomes.
- `WifiScanOperation.kt`: Android-free ownership/freshness tracker and permission/Wi-Fi/location access policy. It rejects stale result sets and prevents old broadcasts/timeouts from completing a newer request.
- `ScanData.kt`: application survey models.
- `PointsOverlayView.kt`: draws survey points, routes, notes, and calibration geometry in original-image coordinates transformed through PhotoView's matrix.
- `ImageCoordinateMapper.kt`: converts between original floor-plan pixels and the potentially downsampled drawable used by PhotoView.
- `EkahauReportBuilder.kt`: maps application models into ESX DTOs and binary tracks.
- `EkahauModels.kt`: JSON DTOs and ESX constants.
- `BinaryDataSerializer.kt`: bounded big-endian ESX Wi-Fi track writer with representable-range checks.
- `EsxProjectImporter.kt`: maps bounded archive metadata, display payloads, notes, and route geometry into the local UI index; imported Wi-Fi/spectrum binaries stay opaque.
- `BinaryTrackReader.kt`: strict ESX Wi-Fi track reader used for generated-writer compatibility tests, never for imported project indexing.
- `NoteImageMetadataReader.kt`: bounded note-image metadata decoding and dimension/pixel validation off the UI thread.
- `ThroughputModels.kt`: per-point throughput results (`PointThroughput`, one `ThroughputTestResult` per target) and device-side `ThroughputSettings`.
- `Iperf3Client.kt`: minimal iperf3 TCP client (control protocol, one stream, download = reverse, upload).
- `HttpSpeedTest.kt`: time-bounded HTTP download/upload with parallel streams (Cloudflare by default, any compatible URL).
- `ThroughputRunner.kt`: runs the configured targets after a Stop-and-Go scan; null + `error` for anything not measured, never 0.
- `ThroughputProbe.kt`: Android boundary; binds every connection to the Wi-Fi `Network` and reads the associated AP.
- `ThroughputSettingsDialog.kt`: SharedPreferences store and settings dialog. Server names/URLs live on the device, never in the code.
- `PerformanceExport.kt`: `wiprober-performance.json` and the export ZIP (untouched ESX + that file + `wiprober-report.html`). It is never written inside the ESX.
- `SsidCoverage.kt`: Android-free per-SSID point states (ok, weak, SSID not detected in a valid scan, no local measurement), point labels and tap hit-testing.
- `SurveyReport.kt`: readable per-floor/per-SSID report model and its self-contained HTML.
- `Requirements.kt`: Android-free report verdict: `VerdictEvaluator` always judges coverage and the second AP with the signal profile, and the optional `requirements` thresholds on top (meets / does not meet / not conclusive per point and per SSID/floor; null is missing data, never 0).
- `MapDerivations.kt`: Android-free memoized map derivations (network, markers, statuses, coverage samples, suggestion) and `LatestOnly` for background layers.
- `ApNames.kt`: the user's BSSID → AP name table (`apNames` / `ap-names.csv`), BSSID normalization, and `ApLabels` (name, band, channel, inferred vendor of one radio); display only, never inferred or merged.
- `BeaconIdentity.kt`: what a beacon says about its AP (vendor elements, WPS, advertised name), extracted when scanning; the ESX keeps its own 512-byte elements.
- `ApIdentity.kt`: bundled IEEE OUI registry (`res/raw/oui_registry.gz`, not an ESX asset) and the inferred vendor/model of each radio with its source, plus the per-floor AP inventory. Inferences are labelled as such and never group BSSIDs.
- `PointTemplate.kt`: parser of point templates (`wiprober-points` JSON or CSV) with plan-size scaling and repeatable ids.
- `PointActionsDialogs.kt`: point actions (measure again / active tests only / new point), template preview and map-SSID picker dialogs.
- `SurveyGuide.kt`: Android-free survey guide: grid next-point suggestion (needs a calibrated scale), coverage samples (Continuous scans placed along the route by time) and the RSSI colour gradient.
- `SurveyGuideSettingsDialog.kt`: device-side guide settings (spacing, coverage radius, SSID filter) and their dialog. Skipped guide cells are persisted with the floor (`skippedSuggestions`), never exported.
- `ApLayout.kt`, `ApHistory.kt`, `ApEditSession.kt`, `ApLayoutStore.kt`, `SurveyApMode.kt`, `ApsExport.kt`: the APs placed on a floor (*Place the APs*). The APs belong to the **floor**, never to a measurement or a mode; `ApHistory` keeps the **versions** of their layout (`aps/<floorId>.json`: `versions` + `usedIds`, and the layout in force as `aps` for older readers). A version is valid from its `effectiveAt` until the next one; `effectiveAt == null` is the layout valid from the beginning (also a pre-versions file, read as one `assumed` version) and **no date is ever invented** for it. Two kinds of edit, never mixed: *correct* (the version is fixed in place, no physical change recorded) and *new version* (a draft that is saved once, with a date that may be in the past and an optional note, after confirmation; one version per session of editing, not per move). **One inventory:** Home's nodes (`HomeSession.nodes`) are derived from the AP layout in force (`HomeFlow.nodesOf`: the APs with radios, same ids), never marked twice; `HomeModeController.syncNodesFromLayout` keeps them in step, and the radios a scan learns go back to the AP (`Event.RadiosLearned`). `MeasurementMeta.nodes` is a **legacy snapshot**: readers (comparison, `HomeExport`) take the nodes of a measurement from `ApHistory.nodesAt(its end)` and fall back to it only when the floor has no AP history. An AP keeps its id when moved or renamed, and an id that any version ever had is never reused (`usedIds`). Everything that needs "the APs" at a moment reads `ApHistory.layoutAt(instant)`; a measurement that crosses a change (`spansChange`) is flagged, never given one layout silently. `ApEditSession` is Android-free (tested); `SurveyApMode` only draws it and asks. `ApsExport` writes `wiprober-aps.json` (version 1, additive keys): `aps` is the layout in force at the end of the measurement, `layoutVersionId`, `layoutSpansChange` and the whole `versions` list.
- `WifiOptimization.kt`: the **Wi-Fi optimization** options (`OptimizationProfile`: Smart Home 80/15/5, Balanced 30/40/30 default, High Performance 10/40/50 for 2.4/5/6 GHz; `ConnectionMode`; backhaul band and minimum) and `EffectiveHomeParams`, **the single place** that turns the settings (`SurveyGuideSettingsStore`: project over defaults) into the `HomeParams` that the controller, planner, result, reconfiguration and export use: no component keeps its own defaults, and a change recomputes from the same readings. The profile is a weighting of per-band **coverage** only (never RSSI, never speed or stability) and is independent of the PDA/voice/data `SignalProfile`; weights are normalised over the bands that could be used. A recommendation is saved as shown (`SavedRecommendation`, with `PlanningParams`) and never recomputed with later settings. A chosen backhaul band without readings is never replaced by another.
- `HomeReconfigure.kt`: **Reconfigure my access points** (experimental): `HomeReconfigure.recommend` (move one AP, or keep, or the planner's request for more readings), `diagnose` (per band and AP: measured points covered/weak/without signal, median and P10, dominant-by-signal share, estimated exclusive and overlapping area, estimated link, "possibly underused" — never "redundant") and `ReconfigValidation` (keep / revert / more measurements, on the **physical points in common**, with the forecast set against what was measured there). Android-free and tested on simulated houses. The estimate is **deliberately conservative**: the planner's residuals are fitted on the joint signal of all APs, so one AP cannot be taken out cleanly: where it is not the expected strongest nothing changes when it goes, where it is only the other APs' path loss plus the negative part of the residual counts, and from its new place it is predicted by path loss less `MOVE_MARGIN_DB`. An AP heard in fewer than `MIN_HEARINGS` readings, a fixed one, and any position that makes a band lose more than 10 points or leaves a wireless AP without a link are never proposed; the answer is always experimental, never above medium confidence, and "validated" only after measuring again. It is saved as shown (`HomeSession.reconfig`, with the parameters and the per-point predictions) and exported in `wiprober-home.json` (`reconfiguration`), never recalculated with later settings. The move is a new version of the AP layout (`ApMark` keeps its id), never an added AP.
- `WiproberConfig.kt`: parser of the imported `wiprober-config.json` (throughput, guide, roaming, network tests, HTTP scripts) and of browser HAR recordings; validates names, URLs, write methods (`allowWrite`) and extract paths; strips HAR credentials and moves literal credentials out of definitions (`CredentialSplitter`).
- `WiproberConfigStore.kt`: app-private storage of imported tests/scripts/roaming and, in a separate file, credentials (`files/private-config/`, excluded from backups by `res/xml` rules, as are the projects in `files/projects/`; `BackupRulesTest` keeps both rule files honest — see `docs/security-review.md`); preview before apply.
- `ConfigSecurity.kt`: Android-free credential detection, redaction, post-resolution request validation and the import preview model.
- `ConfigImportDialogs.kt`: import preview and write-confirmation dialogs.
- `NetworkTests.kt`: `dns` (UDP query to the network's DNS server), `ping` (system ICMP ping on the Wi-Fi interface, TCP fallback), `tcp` and `http` tests, ping output parser and minimal DNS wire format.
- `ScriptRunner.kt`: `TimedHttpClient` (HTTP/1.1 client timing DNS/TCP/TLS/TTFB/download separately, one connection per request, Android cleartext policy, bounded responses) and the HTTP script replayer (variables, `${secret.NAME}` credentials, JSON extraction, bounded cookies, checks, redaction).
- `Roaming.kt`: Android-free `RoamingTracker` turning timed Continuous-mode probe attempts (monotonic, session-relative) into association-change and reachability-loss events bounded by observations; the log is kept in `MainViewModel` and saved with the track.
- `ThroughputProgressDialog.kt`: modal progress of a point's tests (step, phase, countdown, finished values).
- `WifiChannels.kt`: channel numbers, channel widths, Wi-Fi standard names and the BSS Load element parser.
- `app/src/main/assets/`: static ESX payloads copied into every export. These files are part of the export contract, not generic sample data.

Do not add more business logic to `SurveyActivity`. Prefer extracting a small, testable boundary (scanner, permission coordinator, survey state reducer/use case, ESX reader/writer, or storage component) as part of the change being made.

## Data and format invariants

- Survey coordinates are pixels in the original floor-plan image, never screen coordinates or zoomed PhotoView coordinates.
- A local project is the unit of import/export and owns one or more floors. Never silently turn separate floors into separate recent projects.
- Persist the active floor snapshot before switching floors; ESX export must snapshot and include every floor.
- `metersPerUnit` is metres per original-image pixel.
- Application timestamps and durations are milliseconds. ESX route points, scanning intervals, and survey duration are nanoseconds. Binary track timestamps are relative milliseconds stored as signed 32-bit integers.
- Binary track files begin with `02 01`, use big-endian values, and address AP measurements by their index in the matching `accessPointMeasurementIds` list.
- Every ESX entity ID written by nimWifi must be a canonical UUID string. IDs referenced across `project.json`, `floorPlans.json`, `surveyLookups.json`, `survey-*.json`, image payloads, notes, AP measurements, radios, and binary files must remain referentially consistent.
- `PROJECT_CONFIG_ID` must continue to match the ID in `app/src/main/assets/projectConfiguration.json`. The Wi-Fi adapter ID in every `WifiTrack` must match the generated `wifiAdapterInformations.json` entry.
- Image metadata must describe the bytes actually copied into `image-<id>` payloads. Do not infer a format solely from an untrusted display name.
- Normalize and validate BSSIDs at boundaries. Do not silently merge different radios; the current product deliberately treats each BSSID as a separate measured AP.
- Never discard an entry from an imported source ESX. A changed export may recompress entries, but the uncompressed bytes of every untouched original entry—including all Wi-Fi and spectrum binaries—must remain byte-for-byte identical.
- Persist the bounded `EsxSourceCompatibility` inventory beside imported `base.esx`. It records archive/schema versions and unsupported opaque tracks, spectrum data, unindexed JSON catalogues, and unknown payloads; verify it again before export.
- Keep imported route/note geometry distinguishable from local survey data. Imported survey JSON/BIN is read-only; Undo and report generation affect only nimWifi additions.
- A schema-v2 imported workspace has already lost its original archive and remains a documented legacy lossy project. Re-import the source ESX before claiming the schema-v3 preservation guarantee.

When changing ESX handling, add fixture-based tests that validate JSON relationships, ZIP entries, time-unit conversions, binary reader/writer compatibility, and malformed/truncated input. A writer test that is read only by the project's own reader is necessary but not sufficient for Ekahau compatibility.

## Throughput export

- Projects with throughput results export a ZIP holding the ESX exactly as a plain export would produce it plus `wiprober-performance.json`. Never add nimWifi files inside the ESX and never fill `throughputSessions`/`pingSessions` without a real Ekahau reference fixture.
- Rows join the ESX of the same ZIP by `surveyId` and across exports by `pointId`/`runId` (and `floorPlanId` + `x`/`y`, original floor-plan pixels, identical to the survey route point). Local survey IDs are regenerated on every export.
- Active runs and planned points never change the ESX: an imported project with only those additions exports its source archive byte for byte.
- Judge each SSID on its own in maps and reports; never let another SSID's signal fill gaps of the selected one.

## Network tests and imported configuration

- Never put internal hosts, URLs or credentials in the code or the repository; they come from the imported configuration or device settings. Repository examples use `example.com` names.
- Bind every test socket and HTTP connection to the Wi-Fi `Network`. Without Wi-Fi, send nothing and report `not connected to a Wi-Fi network`.
- Tests at one point run sequentially, never in parallel. Anything not measured is `null` with the reason in `error`, never `0`. A server that cannot be connected to skips its remaining phases — except an HTTP transfer whose URL the network's proxy may carry (manual not excluded, or PAC): a failed direct TCP check proves nothing there, so HTTP is tried through that route (RC4).
- HTTP 429 is `rate_limited` (the server limits requests), never a network failure nor a rate: bytes moved before it are diagnosis only, and the endpoint is not asked again before its `Retry-After`. HTTP 407 is `proxy_auth_required`.
- Replayed requests are read-only unless the step sets `allowWrite`; the parser and the runner both enforce it, and activating a profile with writes needs explicit confirmation. Exported HTTP targets never include the query string.
- Credentials are stored apart from definitions and referenced as `${secret.NAME}`; never show, export or log their values (nor cookie or extracted values). Keep `docs/wiprober-config.md` in sync.
- Keep `docs/wiprober-performance.md` and `docs/wiprober-config.example.json` in sync with the code; `ExampleConfigTest` parses the example.

## Android and Wi-Fi rules

- Never block the main thread while initiating or awaiting a scan, decoding a large image, parsing an ESX file, or writing an archive.
- Model a Wi-Fi scan as one owned operation with a result, failure, and timeout. Do not allow overlapping requests to overwrite callbacks or associate results with the wrong map coordinate.
- Registration of a broadcast receiver must have an explicit, idempotent lifecycle and a matching unregister path.
- Keep Stop-and-Go and Continuous pending actions distinct across permission, Wi-Fi-panel, and location-settings round trips. Resuming one mode must not accidentally invoke the other.
- Treat scan throttling, missing/stale broadcasts, Wi-Fi state changes, denied permissions, and lifecycle cancellation as normal outcomes.
- On every supported version (Android 11+), a scan-results broadcast may belong to the platform or another app. Accept a successful broadcast only when its newest `ScanResult.timestamp` is newer than the pre-request baseline and belongs to the current request window; do not attribute an uncorrelatable negative broadcast to the active request.
- Check permission behavior against every supported API range (`minSdk = 30`, current `targetSdk = 36`) before changing the manifest or runtime flow. Test on a real device; JVM tests cannot validate Android Wi-Fi behavior.
- `ScanResult.wifiStandard`, public beacon Information Elements, scan-availability broadcasts, and `WifiManager.isScanThrottleEnabled` are baseline APIs. Keep API guards only for capabilities introduced after Android 11.
- Wi-Fi capabilities and standards must be mapped deliberately. Add tests/fixtures before changing WPA/WPA2/WPA3/OWE/Enterprise or 2.4/5/6 GHz classification.

## State, storage, and threading

- Expose immutable screen state from the ViewModel. Avoid public mutable `LiveData`, mutable collections mutated in place, and UI types or Activity-owned enums in domain state.
- Make mutually exclusive modes explicit: importing/selecting a map, calibration, note placement, Stop-and-Go scanning, Continuous tracking, import/export, and undo must not race each other.
- Keep the pending scan kind in the ViewModel while Android settings/permission launchers are active. The Android coordinator must never infer whether it is resuming Stop-and-Go or Continuous.
- Keep the scan-access step with that pending request across Activity recreation. Request fine and coarse location together; approximate-only or denied access must offer app settings. Recheck real grants on return and consume a pending action at most once.
- Before opening the export destination picker, inspect every floor for a finite positive scale. Require explicit consent for assumed scales on each export; do not persist that consent as calibration. A valid imported scale, including 0.025, is confirmed.
- Keep `Uri`, `PointF`, PhotoView matrices, Activity Result contracts, permissions, and Settings intents out of `MainViewModel` and `SurveyScreenState`.
- Use an injectable clock/ID source in logic that needs deterministic tests.
- Content URIs and cache files are lifecycle-sensitive. Take persistable URI permission when appropriate or copy input into app-owned storage before relying on it after recreation/process death.
- Never delete the backing files of the currently loaded project before a replacement has been fully parsed, decoded, and accepted.
- Whole-project deletion is the only path allowed to remove an imported `base.esx`; it requires explicit user confirmation and must atomically hide exactly one validated project workspace before best-effort recursive cleanup.
- Retention cleanup must be allow-listed by app-owned directory/prefix and age. Never scan or delete arbitrary cache files, gallery originals, project maps, `base.esx`, or referenced note media.
- Bound archive entry count, per-entry size, total extracted size, decoded image dimensions, and JSON/binary allocations. Keep ZIP extraction confined to a dedicated app cache directory.
- Capture an immutable survey snapshot before export. Missing input/output streams or payload files are export failures, not successful optional steps.

## UI and resources

- Put new user-visible text in `res/values/strings.xml` (English, the default) and its Spanish translation in `res/values-es/strings.xml`; do not add more hard-coded UI strings.
- Keep overlay geometry aligned through PhotoView pan/zoom and test coordinate conversion when changing either view.
- Do not decode full-resolution floor plans or note photos on the main thread without size limits/downsampling.
- Preserve accessibility labels and usable layouts on small screens when adding controls.

## Verification

Run the smallest relevant checks while iterating, then the broader checks before handoff:

```sh
./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleDebug
```

For Wi-Fi, URI, camera/gallery, and lifecycle work, also perform targeted device/emulator checks. For ESX changes, inspect the produced ZIP and, when available, open it in the supported Ekahau version. Record any check that could not be run.

The current external compatibility fixture is archive format `2.0`, project schema `1.8.0`, with Ekahau AI Pro `11.6.0.1`/`11.6.3.1` history. Keep customer ESX fixtures outside the repository and select them through `WIPROBER_ESX_FIXTURE`.

## Builds and releases

- Releases come from tags `vX.Y.Z` (semantic versioning from 4.0.0; `-rc.N` for test builds); `versionCode = X·1 000 000 + Y·10 000 + Z·100 + slot` (slot = N for `-rc.N`, 99 for the stable release) and must keep increasing. Record changes in `CHANGELOG.md`. See `docs/release-process.md`.
- `field-build.yml` records tag, source SHA, versionName/versionCode, APK SHA-256 and signer certificate; it never publishes a release.
- Never commit keystores or signing passwords; the field key comes from repository secrets.

## Git hygiene

- The worktree may already contain user changes. Inspect `git status`, preserve unrelated edits, and never reset or overwrite them.
- Do not commit `local.properties`, build outputs, IDE workspace state, captured maps, note photos, or customer ESX files.
- Keep refactors behavior-preserving and incremental. Separate compatibility changes from structural moves when practical so each can be reviewed and reverted independently.
