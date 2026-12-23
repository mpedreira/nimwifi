# nimWifi

**nimWifi** is an open-source Android application for conducting Wi-Fi site surveys. It allows users to load a floor plan, perform Wi-Fi scans using different modes (Stop-and-Go or Continuous), and export the collected data into the `.esx` format, compatible with Ekahau Pro™.

nimWifi is a **personal project** of [mpedreira](https://github.com/mpedreira), based on [WiProber](https://github.com/htechno/WiProber) by htechno (MIT License). The name is just a name: it started as WiProber's active-survey fork and was renamed for fun. It is shared as-is, without support.

nimWifi requires **Android 11 (API 30) or newer**. On top of WiProber (project hub, multi-floor surveys, ESX import that preserves the original archive) it adds **active surveys**: per-point throughput tests (iPerf3 and Internet), network service tests (DNS, ping, TCP, HTTP), replayed HTTP scripts, a Continuous-mode roaming probe, a survey guide, per-SSID maps and a readable report. Results are exported next to the unchanged `.esx` in a ZIP ([docs/nimwifi-performance.md](docs/nimwifi-performance.md)); [wifianalisys](https://github.com/mpedreira/wifianalisys) turns that ZIP into a full report. APKs are on the [Releases](https://github.com/mpedreira/nimwifi/releases) page; versions, identity and signing are in [docs/release-process.md](docs/release-process.md) and changes in [CHANGELOG.md](CHANGELOG.md).

> **About the `wiprober-*` names.** The file formats keep their original names (`wiprober-config.json`, `wiprober-performance.json`, `wiprober-report.html`, `wiprober-points`) so files made with earlier builds and the tools that read them keep working. They are nimWifi formats.

## Screenshots

| Project hub | Place the APs |
| :---: | :---: |
| [<img src="docs/screenshots/v5-project-hub.png" width="320" alt="nimWifi project hub with New project, Open ESX or project copy, and a recent project">](docs/screenshots/v5-project-hub.png) | [<img src="docs/screenshots/v5-place-aps.png" width="320" alt="nimWifi Place the APs mode: three access points placed on a floor plan, with the scale and grid shown">](docs/screenshots/v5-place-aps.png) |
| Create a project, open an ESX file or a project copy, or resume recent work. | Mark where the access points are on the plan; every later mode works from them. |

Select a screenshot to view it at full resolution.

### Guided modes (5.x)

| Mode picker, no scale yet | Mode picker, scale set | Save a physical AP change |
| :---: | :---: | :---: |
| [<img src="docs/screenshots/v5-mode-picker-no-scale.png" width="240" alt="nimWifi mode picker with Home, Place the APs and House limits disabled because the scale is not set">](docs/screenshots/v5-mode-picker-no-scale.png) | [<img src="docs/screenshots/v5-mode-picker.png" width="240" alt="nimWifi mode picker with Home, Stop-and-Go, Continuous, Place the APs, House limits and Settings">](docs/screenshots/v5-mode-picker.png) | [<img src="docs/screenshots/v5-save-physical-change.png" width="240" alt="Dialog to save the physical change of the APs as a new version, with its date and a note">](docs/screenshots/v5-save-physical-change.png) |
| Without the plan's scale the guided modes (Home, Place the APs, House limits) are disabled. | With the scale set, everything is available. | A physical change of the APs is saved as a new dated version of the layout. |

| Reconfigure: diagnosis | Evolution of the measurements |
| :---: | :---: |
| [<img src="docs/screenshots/v5-reconfigure-diagnosis.png" width="240" alt="Diagnosis of the access points per band, with coverage and overlap">](docs/screenshots/v5-reconfigure-diagnosis.png) | [<img src="docs/screenshots/v5-evolution.png" width="240" alt="Evolution chart of the coverage per band across three measurements">](docs/screenshots/v5-evolution.png) |
| Per band and AP: coverage, who is strongest, estimated overlap (experimental). | Coverage per band across the dated measurements of a floor. |

These screens come from a demo project with a synthetic plan, on an Android phone.

## Features

*   **Interactive Floor Plan:** Load an image, a **PDF** (you choose the page) or an **AutoCAD DXF** as a floor plan, with support for zoom and pan. A PDF or a DXF is turned into an image when you choose it; the scale is still set in the survey by marking a known distance. AutoCAD's `.dwg` (a closed format) is not supported yet: save it as DXF (ASCII) or export it to PDF. A DXF is drawn as lines (lines, polylines, arcs, circles, ellipses, splines and blocks); text, hatches and dimensions are left out.
*   **Local Project Hub:** Create a project, open an ESX file, or continue one of the most recently used local projects.
*   **Project Status and Management:** Recent projects expose explicit loading/error states and a confirmed local-delete action. The survey screen shows active-floor counts and complete-project export results.
*   **Multi-floor Projects:** Import every supported floor from an ESX archive, switch floors while surveying, and add new named floor plans.
*   **Two Survey Modes:**
    *   **🔴 Stop-and-Go:** Tap a point, wait for a scan, move to the next point. High precision.
    *   **👣 Continuous (New in v2.0):** Tap "Start", walk along a path, and tap to mark turns. The app scans continuously in the background. Faster data collection.
*   **Advanced Data Collection:** Gathers comprehensive data for each network, including SSID, BSSID, RSSI, frequency, security standard (802.11ax/ac/n...), and raw Information Elements (IEs).
*   **Dynamic Adapter Info:** Automatically detects your device model (e.g., "Samsung S23") and injects this metadata into the project file.
*   **Note-Taking:** Add text and photo annotations directly onto the map to document access point locations, obstacles, or other points of interest.
*   **Scale Calibration:** Set the physical scale of the map for accurate-to-reality measurements. It is offered the first time a floor is opened (you can skip it): it warns when the distance you marked is too short for the plan, and tells you how big the plan is with the scale so you can check it matches.
*   **Ekahau-compatible `.esx` Export:** New projects are generated from scratch with the required JSON files, binary Wi-Fi tracks, floor plans, and attached note images. Imported projects keep the complete source archive and append nimWifi surveys without regenerating the original measurements.
*   **`.esx` Import:** Imports floor plans, route geometry, scale, and map-positioned picture notes for display. Original Wi-Fi tracks, spectrum data, and unknown payloads remain opaque and are preserved for the next export.

Added in this fork:

*   **Per-point throughput tests:** after each Stop-and-Go scan, download, upload and latency (min/avg/jitter) against your own **iPerf3** server and an **Internet** speed test (Cloudflare by default, any compatible URL such as LibreSpeed). All test traffic is bound to the Wi-Fi network, never mobile data. A progress dialog shows each phase.
*   **Connected-link details:** for each test, the associated AP (SSID, BSSID at start and end to detect roaming, RSSI), transmit/receive link rates, channel, channel width, Wi-Fi standard, the AP's *BSS Load* (clients and channel utilisation) and the phone model.
*   **Network service tests:** configurable `dns` (query sent straight to the Wi-Fi's DNS server), `ping` (ICMP, TCP fallback), `tcp` (port) and `http` (DNS/TCP/TLS/first-byte/download breakdown) tests at every point, like the AutoTest of commercial survey tools. `${gateway}` and `${dns}` come from the network itself.
*   **HTTP scripts:** replay a recorded user flow (login → token → query) at every point, with variables, cookies and checks, each step timed. Import it as JSON or straight from a browser `.har` recording. Read-only unless a step explicitly allows writes.
*   **Roaming probe (Continuous mode):** every 200 ms the associated AP is read and the target is probed; roams (with time without connectivity) and outages are placed on the route you mark on the map.
*   **Measuring modes and APs:** a full-screen picker for **Home** (guided: recommends where the next AP of a mesh should go), **Stop-and-Go** and **Continuous**; **Place the APs** (1 to dozens, shared by every measurement, radios proposed and editable, exported); **New layer / Finish** for dated measurements; **Compare measurements** from any mode; **foreign (rogue) APs**; photos with a note; and project default settings. [User guide](docs/home-mode-guide.md) · [guía en castellano](docs/home-mode-guide.es.md).
*   **Dated measurements:** keep the history of a plan (before and after moving a node) as dated measurements, compare any two and see the evolution. A project exports as one ZIP with a folder per measurement. See [Dated measurements](#dated-measurements-fork).
*   **Survey guide:** once the scale is calibrated, a grid suggests the next Stop-and-Go point (tap to measure there, long-press to move, *Skip* unreachable cells) and measured areas are shaded with a signal-coloured gradient.
*   **Reuse points and plan ahead:** tap an existing (local, imported or planned) point to measure there again or run active tests only; import a point template ([details](docs/point-templates.md)). The map and the readable `wiprober-report.html` show one SSID at a time: good, weak, SSID not detected, or no local measurement. The report is in Spanish, for Operations: each floor/SSID section opens with **Cumple / No cumple / No concluyente** (coverage and second AP by the signal profile, plus any declared requirements) and the points with their reasons; then plans per floor and SSID (each plan embedded once, points coloured by verdict with their dBm), worst points, private iPerf3 / Internet (provider, city and observed data centre) / internal services by alias, and roaming events with milliseconds. It is offered on every export, also for passive or Continuous-only surveys.
*   **Point sheet and skip:** tap a point → *View results* for its scans and every run; *Skip point* in the progress dialog when a point's tests are not needed.
*   **Signal profiles:** handheld (−67/−72 dBm), voice (−67/−67) and data (−70/−75) decide when a point is weak, the same as wifianalisys.
*   **Background-safe:** a foreground service keeps Continuous tracks and active tests running with the screen off; autosave retries and warns when it keeps failing.
*   **Configuration screen:** roaming probe, network tests, HTTP scripts and credentials (names only) on the phone; import a JSON, HAR or configuration ZIP ([commented example](docs/examples/nimwifi-config-example.zip)), export the current configuration.
*   **Imported configuration:** servers, credentials, tests and scripts are never in the code. They are imported on the phone from a `wiprober-config.json` ([example](docs/wiprober-config.example.json)), kept in app-private storage and excluded from backups. Imports are previewed before activation, credentials are stored apart from definitions and stripped from HAR recordings ([details](docs/nimwifi-config.md)).
*   **Project copy:** back up a whole project (floors, scale, photos, planned points, scans, routes, active runs, IDs and `base.esx`) and restore it on another phone, with verification and an explicit decision when the project already exists ([details](docs/project-backup.md)). An analysis ZIP is not a copy: opening one imports its ESX only.
*   **Performance export:** projects with results export a ZIP with the untouched `.esx` plus `wiprober-performance.json`, joinable with the ESX by survey ID or by floor-plan position.

## Limitations & System Requirements

This is a personal, non-commercial, open-source project. Please be aware of the following system limitations:

*   **Wi-Fi Scan Throttling:**
    *   **The Issue:** Android limits third-party apps to **4 scans per 2 minutes**.
    *   **It adapts by itself.** nimWifi reads the "Wi-Fi scan throttling" setting (Developer Options) when a measurement starts and again when you come back to the app; if it cannot be read it behaves as if the limit were on.
    *   **Limit off:** Stop-and-Go asks for a fresh scan at every point and Continuous asks for the next one as soon as the previous has its result.
    *   **Limit on:** nimWifi asks for a scan when the budget allows and otherwise takes a fresh scan the system made after you reached the point. If none can be had, Stop-and-Go says *Wi-Fi scanning is temporarily limited. RF point pending* and lets you retry that same point; Continuous keeps recording the route, the link signal and the roaming probe, shows *The route is still being recorded*, and leaves a gap where there is no RF scan. Turning the limit off in Developer Options still gives the fastest, most complete surveys.
*   **Location Services (GPS):** Android requires Location Services to be enabled to see Wi-Fi networks. The app will prompt you to turn it on.
*   **No "My Networks" Detection:** The app currently does not automatically identify or flag your own networks ("My Networks"). This must be done manually within Ekahau Pro after import.
*   **No AP Merging:** nimWifi creates a new, separate access point (`accessPoints.json`) for every unique BSSID found. It does not attempt to group multiple radios (e.g., 2.4-GHz and 5-GHz radios) under a single physical access point device. This grouping should be performed manually in Ekahau.
*   **ESX Editing Scope:** nimWifi does not display or edit imported RSSI/frequency/spectrum measurements, walls, requirements, or AP grouping. Schema-v3 projects preserve those source entries unchanged and add new nimWifi survey data alongside them. New projects still contain the supported nimWifi-generated subset. Projects imported by older schema-v2 builds must be re-imported from their original ESX to gain source-preservation guarantees.
*   **No noise floor / SNR:** Android does not expose the noise floor, so neither the scans nor the throughput tests report noise or SNR.
*   **Network access (fork):** this fork requests the `INTERNET` permission for the optional tests. Nothing is sent unless you enable a test or import a configuration, and then only to the servers you configure (and `speed.cloudflare.com` for the default Internet test). Trusts user/MDM-installed CAs so corporate HTTPS servers can be tested.
*   **ICMP ping:** Android apps cannot send ICMP directly; the system `ping` bound to the Wi-Fi interface is used and, where a device does not allow it, a TCP ping (reported as `method: "tcp"`).
*   **Association and DHCP timing:** apps cannot disconnect and reconnect Wi-Fi on Android 10+, so association/authentication/DHCP times are not measured.
*   **Roaming probe and scans:** while Continuous mode scans, the radio leaves the channel; outages that overlap a scan are flagged (`duringScan`).
*   **Android Version:** nimWifi v3 requires Android 11 (API 30) or newer. Android 10 and older devices cannot install or update to v3. Public beacon Information Elements and `wifiStandard` are part of the v3 scan baseline, although the exact IE set still depends on the device chipset and driver.

## Getting Started

### Prerequisites
*   Android Studio (latest version recommended)
*   An Android device with Android 11 (API 30) or higher.

### Building and Running
1.  Clone the repository: `git clone https://github.com/mpedreira/nimwifi.git` (nimWifi) or `https://github.com/htechno/WiProber.git` (the original WiProber).
2.  Open the project in Android Studio.
3.  Let Gradle sync and download all dependencies.
4.  Build and run the application on your device.

### Installing a prebuilt APK (fork)

Each fork release on the [Releases](https://github.com/mpedreira/nimwifi/releases) page attaches the APKs of its two builds and a `SHA256SUMS` file with their hashes (`sha256sum -c SHA256SUMS`):

- `nimWifi-X.Y.Z.apk` — the **release** build (`com.mpedreira.nimwifi`), optimised and signed with the project's release key. Use this one in the field (from 4.1.1; earlier releases and 4.2.2 attach only the debug build).
- `nimWifi-X.Y.Z-debug.apk` — the **debug** build (`com.mpedreira.nimwifi.debug`), signed with the debug key of the machine that built it, for testing.

They are different apps for Android: both can be installed at the same time, each updates only its own kind, and a project moves between them with *Back up project* → restore. Open the release on the phone, download the APK and install it; it installs next to the F-Droid build. The app can also look for newer releases itself (see *Updates* below). Export your projects before uninstalling any build. Versions, codes and dates are in [docs/release-process.md](docs/release-process.md); what changed is in the [CHANGELOG](CHANGELOG.md).

### Building an APK on GitHub

Open **Actions → Build APK → Run workflow**, select the branch, and start the build. Pull requests targeting `main` also run this workflow; ordinary pushes and tags do not automatically build or publish a release.

The workflow runs JVM tests and Android lint, builds the app and instrumentation-test APKs, and uploads the app as the **nimwifi-debug-apk** artifact. Download that artifact from the successful run and extract **nimWifi-debug.apk**. It includes the source commit, APK metadata, and a SHA-256 checksum. Artifacts are retained for 30 days; device tests and the external customer ESX fixture are not run on GitHub.

This is a debug-signed APK (`com.mpedreira.nimwifi.debug`), not a production-signed release. GitHub runners may generate different debug keys between builds, so an existing debug installation may not accept an update. Export your projects before uninstalling: uninstalling removes app-owned projects and their source archives.

## How to Use

### Projects
1.  On the start screen, tap **"New project"** or **"Open ESX or project copy"**. A page first says what to look for (a PNG or JPG of the floor plan seen from above; or an `.esx` / project copy ZIP) and opens the file picker; the chosen file is shown and you confirm it with **Continue** (or pick another). **Add floor…** in the survey screen opens the same page.
2.  A multi-floor ESX is imported as one project and initially opens on its first floor.
3.  Use the anchored **Floor** dropdown on the survey screen to switch floors. Its last item, **Add floor…**, creates another named floor.
4.  Projects are copied into app-owned storage, autosaved, and appear under **Recent projects** for later use. For an imported project, the complete original ESX is retained as an immutable source archive.
5.  Use the three-dot action on a recent project to delete its complete local workspace. This is permanent and includes the retained source ESX, so export a copy first if needed.

### Modes and the footer
The first time a floor is opened the app offers the scale (you can skip it) and asks how you want to measure: **Home** (guided), **Analysis · points** (Stop-and-Go) or **Analysis · continuous route**; an optional confirmation (*Ask before starting*) can be turned off. The footer is one sentence and three controls: the **mode chip** (tap it to change mode or to choose what a tap measures), the **main button** of the mode, and **Undo**. *Scale*, *Note*, *Measurements…* and *House limits…* are in the ⋮ menu.

### Stop-and-Go Mode (Default)
1.  Open or create a project.
2.  Choose what a tap measures: tap the **mode chip** at the bottom left and, under *When measuring*, pick **Measure coverage** (the passive scan only) or **Coverage + performance** (the same scan, then the active tests of the current profile). The choice is kept across rotations and permission or settings round trips.
3.  Tap on the map to measure. A dot appears; wait for the scan to finish. Repeat.
4.  Survey menu → **Colour points by verdict** colours each point by the report's verdict (green meets, red does not, grey not conclusive: coverage and second AP by the signal profile, plus any declared requirements); the coverage gradient stays by signal. Off by default (points by signal).
5.  **Put in the wrong place?** Long-press the point and drag it to the right place: it is drawn above your finger so the spot stays visible, shown red if it is too close to another point, and **Undo** puts it back. All its scans move together and keep their identity. Points imported from an ESX cannot be moved (the original file is never changed).
6.  **Optional GPS:** survey menu → **Record GPS position** (off by default; it asks before turning on). With it on, each scan and the start and end of each route record the phone's **GPS or network position** in the background (up to ~12 s, nothing waits for it), kept in the project and written to `wiprober-performance.json` (`scanPoints`, `site`, never the ESX) to place the site in the world and check the plan position. Nothing is read with it off. Indoors there is often no fix: the file then says why instead of inventing one. See [the file spec](docs/nimwifi-performance.md) and the [privacy policy](docs/privacy-policy.md).
7.  Tap an existing or planned point to see its sheet, measure coverage or coverage + performance again at the same point, run **active tests only**, or start a new point there. A badge marks points whose latest tests passed (blue) or failed (red); with planned points or tests, the dock counts pending, coverage, performance and failed points.

### Measuring modes (fork)
Open the picker with **New layer** (or ⋮ → *Add a kind of measurement…*). **Stop-and-Go** and **Continuous** work as always; **Finish** closes the layer. **Place the APs** puts your access points on the plan (tap to add, long-press to edit; the radios are proposed after the first reading). **Home** (needs the plan's scale) starts from the router you placed, asks for one highlighted ring at a time (**Measure here**; a tap never measures; **Can't measure here** drops a spot), and **See result** shows a green zone for the next AP with its best spot (long-press to move it), the coverage before and after per band and how sure the estimate is. **Place the recommended AP** takes you to *Place the APs* and starts the next dated measurement, which asks for the same spots. **Compare measurements…** (any two, any mode) is in the ⋮ menu. House limits are optional. The full guide, with what to do when something does not look right: [docs/home-mode-guide.md](docs/home-mode-guide.md). The design: [docs/home-mode.md](docs/home-mode.md).

### Dated measurements (fork)
⋮ → **Measurements…** lists the measurements of the open plan. **New measurement** can copy the points of the active one as pending so you measure the same spots; tap one to activate it, compare it with the active one (drawn on the plan: green better, red worse, each point with its change written on it; signal only), rename or delete it; **Evolution** shows the coverage of each. Switching never loses a measurement, even if the app is closed in the middle.

### Updates (optional)
Start screen → **Updates**. **Check for updates automatically** is off by default; turning it on explains what it contacts and asks for confirmation. With it on, when the app starts (at most once a day, on a network without data limits, never during a project operation) it asks GitHub whether there is a newer release. **Check now** works whenever you press it. If there is one for your build (release or debug), it asks before downloading, checks the file against the SHA-256 published with the release and against the installed app's signing certificate, and hands it to Android, which asks you to confirm; nimWifi then closes and has to be opened again. Android needs you to allow nimWifi to install apps (once, in its settings). Your projects are kept; back them up first if you can. The choice stays on the device and an imported configuration cannot change it. See [the release contract](docs/release-process.md).

### Continuous Mode
1.  **Optional, for more RF scans:** switch "Wi-Fi scan throttling" OFF in Developer Options (with it on, Continuous still records the route but takes fewer RF scans).
2.  Tap the **mode chip** at the bottom left and select **Continuous**.
3.  Tap **Start route**, then select the start point on the map.
4.  Start walking. The app scans in the background.
5.  Tap again to mark a **Turn** (waypoint). A Magenta line follows your path.
6.  Tap the red **Stop route** action to finish the path. The line turns green.

### Survey guide (fork)
1.  Calibrate the floor scale first; without it the guide is hidden and a hint asks for calibration.
2.  After the first Stop-and-Go point, a blue ring with a cross marks the **next suggested point**: the nearest unmeasured grid cell (default 10 m), preferring the current walking direction.
3.  Tap the ring to measure exactly there, or tap anywhere else to measure there instead. **Long-press** the map to move the suggestion. **Skip** marks a cell as "do not measure" (outside the building, racks); Undo restores it.
4.  Measured areas are shaded around each point and route scan (default 5 m) from red (−85 dBm) through yellow to green (−55 dBm). Configure spacing, radius and an optional SSID in the survey menu → **Survey guide**.

### Throughput tests (fork)
1.  In the survey menu → **Throughput tests**, enable the iPerf3 test (server, port, target name shown in the export) and/or the Internet test (download/upload URLs, Cloudflare by default). Durations are seconds per direction (default 5).
2.  Measure Stop-and-Go points with **Coverage + performance**: after each scan a dialog shows every phase with a countdown and the values already measured. An unreachable server is skipped quickly (unless a web proxy may carry its HTTP test). *Probar servidor* checks the selected Internet server first.

### Get the results online (no install)
Open **[wifi.apazon.org](https://wifi.apazon.org)**, choose the ZIP that nimWifi exports (or an `.esx`) and get the **analysis report**: coverage per band, roaming, channels, foreign APs, the placed APs, what Home mode recommended, the reconfiguration of your APs and how the coverage evolved between measurements. The analysis runs **in your browser**: the file is **never uploaded** anywhere (there is no server to receive it), so nothing of your survey leaves your device. The first visit downloads the analysis engine from the same site (about 7 MB over the network, cached afterwards). The report can be saved from the page. It is the open-source [wifianalisys](https://github.com/mpedreira/wifianalisys), which you can also run locally.

### Imported configuration: network tests, scripts and roaming (fork)
1.  Prepare a `wiprober-config.json` (start from the [example](docs/wiprober-config.example.json)) or record a browser `.har` (Developer tools → Network → *Save all as HAR*; only GET requests of documents/XHR/fetch are kept).
2.  In the survey menu → **Configuration…** → **Import file…**, select it. The dialog lists the imported tests, scripts and roaming probe; **Remove tests & scripts** clears them.
3.  Network tests and scripts run after the throughput tests at every point measured with **Coverage + performance** (or *Active tests only*). The roaming probe runs during Continuous tracks.
4.  Use a read-only test account in scripts: credentials in the file are stored in clear text on the phone.

### Export
If the plan has several dated measurements, the export ZIP holds **one folder per measurement** (`<project>-YYYYMMDDHHMM/`, each with its `.esx`, `wiprober-performance.json` and report; with several floors, one folder per moment in the project's history; see [the format](docs/nimwifi-performance.md#export-with-several-measurements)). Otherwise: tap **"Export ESX"** to generate one `.esx` containing every floor currently stored in the local project. In this fork, a project with performance results (throughput, network tests, scripts or roaming) is exported as a **ZIP** with that same `.esx` plus `wiprober-performance.json` ([specification](docs/nimwifi-performance.md)). A new project is generated from scratch; an imported project preserves all original archive entries and overlays only nimWifi additions or supported edits. For an imported project the export menu also offers the **exact copy of the source ESX** (byte for byte, same SHA-256); before a working export with changes, the app lists which floors change (new floor, assumed or changed scale, local scans, routes or notes) and which source catalogues may be rewritten (e.g. only `floorPlans.json` when the assumed scale is accepted); every other original entry stays identical. Export runs behind a labelled progress state and reports the number of floors, points, routes, and notes written. The whole file is first built and checked in app storage (ZIP structure, the nested `.esx`, `wiprober-performance.json`, report) and only then copied to the chosen destination; if that copy fails midway the app says the destination may hold an incomplete file, because document providers do not replace files atomically.

### Import
On the start screen, tap **"Open ESX project"** and select a project. All supported floor plans are imported together; use the selector in the survey screen to move between them.

## Post-Processing in Ekahau Pro

After importing the `.esx` file into Ekahau Pro, you will need to perform a few manual steps to finalize your project:

1.  **Set "My Networks":** Add Stars in the Network menu.
2.  **Group Radios:** To group multiple radios (BSSIDs) under a single physical AP, navigate to **Project -> Measurement Grouping Options** and configure the desired grouping logic.
3.  **Auto-Place Access Points:** To estimate the location of the access points on the map, use the **Auto-Placing** feature.

## Release optimization checks

Release APKs use R8 and resource shrinking. `@JsonModel` marks the reflection-based
Gson models whose field names and generic types must remain compatible with saved
projects and ESX catalogues. Apply it to any new model serialized through Gson.

Run the minified storage and export tests on a connected device in a separate
`com.mpedreira.nimwifi.r8validation` package (does not replace the installed app):

```sh
./gradlew connectedR8ValidationAndroidTest -Pr8Validation \
  -Pandroid.testInstrumentationRunnerArguments.class=com.mpedreira.nimwifi.ProjectRepositoryInstrumentedTest,com.mpedreira.nimwifi.EsxExportServiceInstrumentedTest
```

This opt-in variant inherits release optimization settings and uses the debug
signing key. Its additional rules retain shared test-runtime dependencies and the public
methods/constructors called from the separate instrumentation APK;
project/ESX model rules are identical to release. Production releases do not use
these instrumentation rules. Run normal debug checks without `-Pr8Validation`.

## Contributing

**nimWifi** is a community-driven project, and your contributions are welcome!

*   **Have an idea or a bug fix?** The best way to get it into the project is to implement it yourself and submit a PR.
*   **Want to request a feature?** You are welcome to open an issue to discuss it.

I'm a wireless engineer, just like many of you, not a full-time developer. Let's build this tool together!

## License
nimWifi is licensed under the **GNU General Public License, version 3** (`GPL-3.0-only`) - see the [LICENSE](LICENSE) file.

It is based on [WiProber](https://github.com/htechno/WiProber) by htechno, which is released under the **MIT License** (Copyright (c) 2025 htechno). That notice stays with the code that comes from WiProber: see [LICENSE-MIT-WiProber](LICENSE-MIT-WiProber). The MIT License is compatible with the GPL, and the additions of this fork are released under GPL-3.0 from version 5.5.1 on. Earlier releases (up to 5.5.0) were published under the MIT License and stay available under it.

---
*Disclaimer: Ekahau Pro™ is a trademark of Ekahau. This project is not affiliated with, endorsed by, or sponsored by Ekahau.*

---
## Third-Party Libraries and Assets

This project uses some third-party libraries and assets. Here are their licenses:

*   **Material Design Icons:** The icons used in this app are provided by Google ([Apache License Version 2.0](https://www.apache.org/licenses/LICENSE-2.0)).
*   **PhotoView by Chris Banes:** Licensed under the [Apache License Version 2.0](https://www.apache.org/licenses/LICENSE-2.0).
*   **Gson by Google:** Licensed under the [Apache License Version 2.0](https://www.apache.org/licenses/LICENSE-2.0).
*   **Coil (Coil-kt):** Licensed under the [Apache License Version 2.0](https://www.apache.org/licenses/LICENSE-2.0).
*   **AndroidX Libraries:** Licensed under the [Apache License Version 2.0](https://www.apache.org/licenses/LICENSE-2.0).
*   **IEEE MA-L (OUI) registry:** `app/src/main/res/raw/oui_registry.gz` is the public IEEE Registration Authority list ([standards-oui.ieee.org/oui/oui.csv](https://standards-oui.ieee.org/oui/oui.csv), downloaded 2026-11-27), reduced to assignment and organization name; used only to infer AP vendors in the report.

This project itself is licensed under the GPL-3.0 (see [License](#license)); the libraries above are Apache-2.0, which is compatible with it.
