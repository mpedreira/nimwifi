# Changelog

nimWifi is a personal fork of [WiProber](https://github.com/htechno/WiProber) (MIT; nimWifi itself is GPL-3.0 from 5.5.1). Versions follow semantic versioning from 4.0.0. Dates are those of the GitHub release; `versionCode`s and what each release attached are in [docs/release-process.md](docs/release-process.md), and what changed in the results file in the history table of [docs/nimwifi-performance.md](docs/nimwifi-performance.md).

## 5.9.0 — 2026-12-23

A floor plan can now be a PDF or an AutoCAD DXF, besides an image. Nothing else changes: the plan is turned into an image when it is chosen.

### Added
- **PDF and AutoCAD DXF floor plans.** The plan of a new project or of an added floor can be a PDF (a page is asked for when it has several) or an ASCII DXF, besides an image. It is turned into an image when chosen, so nothing else changes: the scale is still set in the survey, and the export carries an ordinary image. A PDF is rendered with Android's `PdfRenderer` (longest side 4096 px, on white); a DXF is drawn from its lines, polylines, arcs, circles, ellipses, splines and blocks (inserted with scale, rotation, arrays and nesting), leaving out frozen or switched-off layers and ignoring a far stray when fitting the drawing; text, hatches, dimensions and 3D are left out and the screen says so. AutoCAD's `.dwg` (a closed format, not supported yet) and the binary DXF are refused with how to get a file that works (DXF ASCII or PDF). The unit a DXF declares is shown as a hint only. The instrumentation tests of this run on the emulator in CI.

## 5.8.0 — 2026-12-23

A Continuous route can be read around each event (the roaming trace is kept around each cut or AP change, and every RF scan attempt is exported), and planned points can carry a zone of work with its own summary in the report. The results file only gains optional keys.

### Changed
- **The roaming trace keeps the seconds around each event.** With the trace enabled, the attempts within 30 s of each cut or AP change are kept (the closest ones if they exceed the limit); before, the first 3 000 attempts were kept, so an event after the first ~25 minutes of a route had none. A route with no events keeps the first attempts as before.

### Added
- **Zones of work from a label on planned points.** A point template may carry a `zone` (CSV column or JSON key). The report shows, for each SSID, a table by zone with the points planned, measured, that meet, that fail, inconclusive and pending («Muelle 4: 9 de 12 puntos medidos, 2 fallan y 3 pendientes»), and `wiprober-performance.json` has the same under `zones` in each verdict row (additive). Points without a zone are not in any zone; a zone nobody planned points for is not required. Same criteria in every zone for now.
- **`rfScanWindows`** in each Continuous session of `wiprober-performance.json`: every RF scan attempt (start, end, outcome), so an event can be set beside the scans around it. Additive; readers that do not know it ignore it.

## 5.7.0 — 2026-12-23

Wi-Fi scanning adapts to the system's scan limit, roaming and second-AP verdicts stop passing without evidence, radios can be joined into one AP, and a project copy can be restored again. The results file (`wiprober-performance.json`) is unchanged.

### Changed
- **Wi-Fi scanning adapts to the system's scan limit** in Stop & Go and Continuous. The setting is read when a measurement starts and when the app comes back (limited if it cannot be read). Limit off: a fresh scan is asked for at every point, and in Continuous the next request waits for the previous result or its timeout. Limit on: a scan is asked for when the budget allows (in Continuous at most one every 30 s) and otherwise a fresh scan the system made after the point was needed is taken; one older than that is never accepted. When the limit stops a refresh, Stop & Go keeps the point as *RF pending* (same coordinate, point and measure) with a persistent notice and a *Retry scan* action, and the retry completes that point once; Continuous keeps the route, the link signal and the roaming probe and shows *The route is still being recorded* until a fresh scan arrives. A refusal with no clear cause says *Could not start the Wi-Fi scan*. **Continuous mode is no longer refused when the limit is on.** The second AP is still computed only from valid RF scans (BSSID for ungrouped radios).

### Added
- **Join radios of an AP** (menu → *Join radios of an AP…*): choose two or more radios of the network you are looking at and say they are one AP, **without placing it on the plan**. Only the second-AP criterion uses it (two radios of one AP count once). A radio belongs to one group; a group has no position or history and applies to every capture; an AP placed on the plan with its radios wins over a group. Stored per floor in `radio-groups/<floor>.json` (so a project copy keeps it). It is not exported to the results file yet.
- **APs of other floors** (menu → *APs of other floors…*): in a project with several floors, which APs placed on another floor each floor hears, with the best signal and in how many points. It comes from the readings alone (the radios of your APs decide which floor an AP is on); no model of the building, no alignment between plans and no estimate of the loss between floors. It needs the APs of the floors to have their radios.

### Changed
- **Roaming criteria need evidence.** A zero-loss floor used to pass a roaming requirement even if no probe had run. Now `roaming.maxLossesPerFloor` and `roaming.maxOutageMs` pass only if the roaming probe made valid attempts on that SSID; with no probe, no valid attempts, attempts that cannot be attributed to the SSID (routes recorded before this version, unless their trace or events name it), stretches without samples, or (for the duration) a probe cadence slower than the limit, the criterion is *missing data* and the report says why. A confirmed cut over the limit is still a failure, and FAIL > MISSING > PASS. Because of this, the roaming verdict of a project recorded with an earlier version can change from *pass* to *missing data* without any new measurement. New routes record the valid attempts per SSID.

- **The second AP is a different physical AP when your APs have their radios.** The *Segundo AP* criterion (and the point colour on the map) used to count distinct BSSIDs, so two radios of one AP were two APs. When the APs placed on the floor have radios, each reading is resolved to the AP that owned the radio in the layout in force **when it was taken** (so a change of radios between versions is read by each capture's date), and the second AP has to be another one. Two confirmed APs that reach their thresholds pass even if another radio is unidentified; a strong radio that no AP claims, with only one known AP, is *missing data* (the unidentified radios are listed); with none that could be a second AP it fails. Radios are never matched by likeness of MAC or by vendor, and the scope (a band, or every band of the SSID) is written in the result. Without radios on any AP (an old project, or APs never given radios) nothing changes: it is judged by BSSID as before. The map and the report use the same calculation.

### Fixed
- **Restoring a project copy** failed with «Project identity does not match its directory»: the copy was opened in its staging directory and the check required that directory to be named after the project. It is checked again once the copy is in place. The instrumentation tests that cover it are now run on an emulator by GitHub Actions on every push to `main`, which is how this was found; the fault was present since 4.0.0-rc.2.

## 5.6.0 — 2026-12-22

Adds a file with every radio heard, its manufacturer and the captures it was heard in, and fixes plans photographed with a rotated camera. The results file (`wiprober-performance.json`) is unchanged; the new data is a separate file, so readers that do not know it keep working.

### Added
- **`nimwifi-ap-inventory.json`** in every export: each radio heard on a floor with its OUI and manufacturer, the AP of *Place the APs* it belongs to, the captures where it was heard and, for each capture, which radios appeared or disappeared since the previous one. Documented in [docs/nimwifi-performance.md](docs/nimwifi-performance.md).

### Fixed
- **A floor plan photographed with a rotated camera** (EXIF orientation 90°/270° and the flips) is saved with the rotation applied to its pixels when imported, so the stored size, the viewer and the exported plan agree and points no longer land on swapped axes. Plans already in a project, and those that come from an ESX, are not changed. Idea and the problem come from WiProber 3.1 (`1f647ed`); the fix here is simpler.

### Honest limits
- Not tried on a device: the inventory file from a real export, and the rotation of a plan photographed with a rotated camera (the arithmetic and the file's content are tested on the JVM; the picture itself is not).
- The manufacturer comes from the OUI registry bundled in the app (or from the AP's own WPS/vendor element): an inference. A virtual BSSID has no manufacturer of its own.
- Plans already in a project, and plans that come from an ESX, are not re-saved.

## 5.5.1 — 2026-12-22

A fix version after a test on a real phone: dialogs and menu entries that did nothing, a "0 dBm" that was no reading, ids in the comparison, and the security hardening of the CI build and of Android backups. Results format unchanged.

### Fixed
- **"What are you changing?"** (Place the APs → Physical change) and the actions of a measurement with a note showed **no choices**: Android hides the list of a dialog that also has a message. A test now fails if any dialog does that.
- **"Versions of the APs…"** and **"Compare measurements…"** in the survey menu did nothing (no click handler). A test now fails if a menu item of the XML is not handled.
- A scan level of **0 is "no reading"**, not a 0 dBm signal: it no longer counts in the other-networks list, in the coverage of a network, in the comparison text or in the report.
- The comparison details **no longer show internal ids** (UUIDs, "AP 12ab…"): points and APs are named as on the plan.
- After **moving an AP** the footer no longer asks to tap the new place; with a **"keep"** answer in Reconfigure it no longer asks to put a node in the marked zone.
- **Evolution chart**: 2.4, 5 and 6 GHz have different colours, and measurements of the same day are labelled with the time.
- An unnamed measurement is no longer listed with its date twice; "in 1 points" is singular; band names follow the app language ("2.4 GHz" / "2,4 GHz") instead of mixing both.
- **House limits…** works from the ⋮ menu in any mode, like in the mode picker. The settings screen is called **Settings**.

### Changed
- **License: GPL-3.0.** nimWifi is now released under the GNU General Public License version 3 (`LICENSE`). The MIT notice of WiProber (htechno) stays in `LICENSE-MIT-WiProber` for the code that comes from it. 5.5.0 and earlier stay under the MIT License.
- **Projects are excluded from Android's cloud backup and from device-to-device transfer** (plans, SSID/BSSID, notes). A phone restored from an Android backup starts without projects; to keep or move one use **Back up project**. The privacy policy says so.
- Build: the *Field build* workflow validates the whole tag (`vX.Y.Z` or `vX.Y.Z-rc.N`) before doing anything and no longer pastes it into shell scripts; `build-info.json` is written with `jq`. `-throughput.N` tags are no longer built. See `docs/security-review.md`, which also explains why user-installed CAs stay trusted (corporate servers).

### Honest limits
- Checked **on a phone** (debug build): the footer after moving an AP, "Versions of the APs…", House limits from the menu and the measurement list. **Not tried on a device:** the 0 dBm fix, the comparison details, the evolution chart, the "keep" footer, the Android backup rules and the new workflow (it runs for the first time on this tag).
- Instrumented tests are built, not executed.

## 5.5.0 — 2026-12-20

A minor version: **undo** in *Place the APs*, AP layout changes marked in the **evolution chart**, more in **Reconfigure** (the strongest AP at each point, a history, the Mixed question), the **other networks of an AP** taken with its radios, and the results readable **online at wifi.apazon.org** (documented). Results format unchanged. **Not tried on a device yet**: see the release notes.

### Changed
- Documentation: the results can be read online at **wifi.apazon.org** (README, user guides, file spec and privacy policy): the exported ZIP is analysed **in the browser**, never uploaded.

### Added
- **Undo in *Place the APs***: the footer's Undo takes back the last edit of the placement (a move, a rename, a deleted AP, the radios, the router), up to 100, in a correction and in a draft of a physical change.
- The **evolution chart marks where the AP layout changed** between two measurements (a dashed mark with a triangle and a legend), and its text lists which APs moved, were added or removed since the previous measurement. (It already drew the routes as dashed lines.)
- **Reconfigure**: the plan shows which AP is the strongest by signal at each measured point (a letter and a colour, with its legend in the result; not the AP a device is connected to); **the earlier reconfigurations are kept** in a history (exported as `reconfigurationHistory`) instead of being overwritten; and in **Mixed** mode it asks once how the AP it would move connects (wired / wireless) before recommending.
- The plain **ESX** option of the export says it does not carry the placed APs, their history or what Home saved (only the ZIP does): an ESX is Ekahau's file and nothing of ours goes inside it.

### Changed
- When the radios of the APs are proposed, the **other networks of the same AP** (guest, IoT…) come along: they share the MAC apart from the last byte, so they are that AP's and no longer show up as foreign. What is planned for the surveyed network does not change because an AP has more networks.

## 5.4.0 — 2026-12-19

A minor version in four parts: **Wi-Fi optimization** (profiles, connection mode, 2.4 GHz), **versions of the AP layout**, **Reconfigure my access points** (experimental) and **one inventory of APs** for Home, plus **foreign APs** you can configure. Results format stays version 2; `wiprober-aps.json` and `wiprober-home.json` stay at version 1 and only gain optional keys (wifianalisys reads them). **Not tried on a device yet**: see the release notes.

### Added
- **Wi-Fi optimization** in the configuration: a **profile** (Smart Home / IoT 80/15/5, Balanced 30/40/30 by default, High Performance 10/40/50 for 2.4/5/6 GHz) with the weights drawn, the **connection between APs** (wireless mesh by default, wired, mixed, unknown) and, for wireless links, the **backhaul** band (automatic = 5 and 6 GHz; 2.4 GHz only when chosen; a band without readings is never replaced by another) and minimum signal (−62 dBm). Project over defaults. The profile only sets how much each band's coverage weighs; the signal thresholds (PDA, voice, data) are untouched and nothing is promised about speed or stability.
- **2.4 GHz in Home planning**, comparisons and the evolution chart: each band has its own propagation model, the weights are normalised over the bands that could be used, the excluded bands are listed, a missing priority band lowers the confidence, and a comparison warns when a band lost more than 10 points of coverage even if another improved. A band the phone **cannot scan** (6 GHz) is told apart from one that was **not detected**.
- **One place for the planning parameters** (`EffectiveHomeParams`): the controller, planner, result and export take them from the settings and recompute when they change, without measuring again. Each recommendation is **saved as shown with the parameters it was made with** and exported (`wiprober-home.json`: `planning`, `recommendation.source`, `params`, `backhaul`, `weightPct`, `unsupported`) instead of being recalculated with later settings.
- **Versions of the AP layout.** The APs still belong to the floor and are shared by every mode, but their layout has a **history** with a date for each physical change. *Place the APs* asks whether you are **correcting what is documented** (fixed in place, no change recorded) or recording a **physical change** (a draft saved once, after confirmation, with the date and time it took effect, which may be in the past, and a note). *Versions of the APs…* lists them and shows any on the plan. A moved AP keeps its identity and an id is never reused. Each measurement uses the layout in force when it was taken; a comparison says which APs changed between its two dates; a measurement that crosses a change is flagged, never given one layout silently. Projects from before keep their layout as one version whose past is unknown, with no invented date. In *Place the APs* an AP can be **fixed or movable** (the router is fixed by default) and, in Mixed mode, **wired or wireless**.
- **Reconfigure my access points (experimental)**, one of three ways on inside Home (with *Place a new access point* and *Validate my Wi-Fi*). It diagnoses the current distribution (per band: measured points covered, weak and without signal, median and 10th percentile; per AP: where it is the strongest, the area covered only thanks to it, the overlap and its estimated link; an AP that dominates few points is only "possibly underused", never "redundant"), and recommends moving **one** AP, or keeping things as they are. It never moves a fixed AP or one it cannot characterise, respects the house limits and the spots you dropped, uses the profile and the connection mode, rules out any position that makes a band lose more than 10 points, and gives a confidence that is never high. The map shows the proposed spot with a dashed arrow and the cells that get better or worse, dashed to say they are **estimated**. *I've moved the access point* carries it out with the same AP (never a new one) as a new version of the layout, starts a measurement asking for the **same spots**, and judges the move on the **physical points in common** (points, not area): keep, revert (a new version equal to the old one) or more measurements, with the forecast set against what was measured. The model's limit is documented in `docs/home-mode.md`.
- **Foreign (rogue) APs, configurable.** In the configuration (project over defaults): show them on the plan (kept, no longer reset on leaving the screen), the **weakest signal that counts** (−85 dBm by default) and whether radios with the **name of your own network** are told apart. A foreign radio with your network's name that no placed AP owns is flagged (red ring, first in the list): usually an AP of yours that was never placed. A radio is mine or foreign according to the layout **in force when each reading was taken**. New menu entry *Foreign APs: list…*.
- **Photo with a note**, the **Place the APs** option, project **default settings**, the **layers list**, **compare from the projects screen** and the single **settings screen** of 5.1 to 5.3 are unchanged.

### Changed
- **One inventory of APs.** Home's nodes **are** the APs placed on the floor (those whose radios are known), with their ids, places and radios. If the router already has its radios and the network is known, there is no router to mark and no scan to make; a move in *Place the APs* reaches Home; the new AP of *Place the recommended AP* is that AP of the inventory, and the radios learned by scanning at it go back to the inventory. The nodes of a measurement (comparison, export) are read from the AP layout in force when it was taken; the copy saved with each measurement is only a fallback for projects with no AP history.
- In **Mixed** mode, *Place a new access point* asks once how the new AP will connect (wired: no wireless link required, the place needs Ethernet; wireless: the link is estimated); until then it is planned as wireless, the stricter case.
- *Place the recommended AP* in Home records a **new version of the layout** (confirmed, with its date).

## 5.3.0 — 2026-12-18

A minor version: **layers** listed under the floor selector (new and delete there), **compare from the projects screen**, Stop-and-Go without a question at each point and the Internet test server shown in the settings. Results format unchanged. **Not tried on a device yet**: see the release notes.

### Changed
- **Layers under the floor selector**: a list with the layer on the plan (pick another to switch), **New layer** and **Delete** right there. *New layer* is no longer in the footer, which keeps only **Finish** while a layer is being measured. Any layer can be deleted, the one on the plan too (another one is put on the plan first; the only layer of a floor cannot be deleted), after saying how many points and routes are lost.
- **Compare measurements** is also in the menu of each project on the projects screen (it asks the floor if there are several).
- **Stop-and-Go no longer asks at each point.** A point still to be measured (the copies from the previous layer, planned points) is measured at once, the way the settings say; the menu only appears on points already measured. Whether *Measure here* also runs the performance tests is now an option in the settings (*Also run the performance tests at each Stop-and-Go point*), also in the picker, and per project over the defaults.
- The Internet test server (the LibreSpeed list) is shown and chosen in the *Performance tests* section of the settings: it was only reachable through the old menu entry.

## 5.2.0 — 2026-12-18

A minor version: **one full-screen settings screen** for the options of measuring and the performance tests. Results format unchanged. **Not tried on a device yet**: see the release notes.

### Changed
- **One settings screen.** The small *Measurement settings* dialog is gone: the picker's **Settings** button, the ⋮ menu's *Configuration* and, on the projects screen, *Settings (defaults of every project)* open the same full-screen configuration. Opened from a project it edits that project's own options over the defaults; opened from the projects screen it edits the defaults. The menu entries *Survey guide* and *Throughput settings* are gone (they are sections of that screen now).

### Added
- **Performance tests on or off** in the configuration: iPerf3 and Internet speed tests, each with its switch (iPerf3 asks for its server when turned on without one); the servers, duration and expected network are edited from the same section.

## 5.1.0 — 2026-12-18

A minor version: a **full-screen picker** to choose how to measure, **New layer / Finish**, **Place the APs** (shared by every measurement), Home mode simplified to measure and recommend, **Compare measurements** from the main menu for any two measurements, foreign (rogue) APs, photos with a note and project default settings, plus the fix of Home mode asking for readings without end. Results format stays version 2; it only gains an optional file (`wiprober-aps.json`). **Not tried on a device yet**: see the release notes.

### Changed
- **How to measure** is chosen on a **full-screen picker** with big buttons (Home, Stop-and-Go, Continuous) and, below, *Place the APs*, *House limits* and *Measurement settings*. Without the plan's scale the guided parts (Home, placing the APs, house limits) are disabled and say why, instead of leaving a half-working screen. The menu has *Add a kind of measurement…* to start another mode in the same layer: all three can live in one plan.
- The left button of the footer is **New layer** (a new dated measurement of the same floor; you choose the mode again) and, while a layer is being measured, **Finish**: it closes the layer, saves and goes back to the projects. It replaces the mode chip. Same button in Stop-and-Go and Continuous.
- The **suggested next point** of Stop-and-Go is **off by default** (turn it on in the measurement settings); the coverage layer stays.
- **Compare measurements** is in the main menu (needs two or more of the plan, from any mode): Home no longer ends with a comparison. Measurements of different modes are paired by distance (2 m, one to one) and the result says how many pairs were made that way and that it is less reliable than measuring the same spots again; continuous routes take part, each scan placed where the walk was at that time.
- In Home, later measurements ask for the **same spots as the previous one** (the copies, with the user's moves) before recommending again, and *I placed it* became **Place the recommended AP**: it takes you to *Place the APs* with the new AP at the recommended spot and, when you press *Done*, starts the next dated measurement. Without a router Home sends you to *Place the APs* first and comes back by itself.
- **Home mode no longer places anything**: the router is the one placed with *Place the APs*, and Home only measures and **recommends where the next AP goes** (*I placed it* adds it to the APs of the floor). A tap on the plan in Home just says so.
- The recommended spot for the next AP is bigger, labelled «AP» and **can be moved** with a long press; *I placed it* starts the node where you left it.
- **Back** now cancels what is half done (calibration, a note, a route about to start, a comparison) before leaving, and the scale question can be dismissed with Back.

### Fixed
- **Home mode kept asking for readings and never recommended the new AP.** Without the house's outline the plan image is taken for the house: the app asked for readings in every direction and distance of the whole image, and the spots it proposed fell outside the walls, one after another. Now, without an outline, the spread asked for is a reasonable minimum (2 distances, 3 directions, 8 readings) and a «can't measure here» spot also takes out what lies further out in the same direction. On simulated houses with a plan three times bigger than the house the recommendation arrives after the 8 readings with at most 14 spots dropped (it took up to 40 before).

### Added
- **Place the APs**: its own option in the picker for putting every access point of the site on the plan (1 to 3 in a house, dozens in a big building; no practical limit (the file is rejected only beyond 2,000)). The APs belong to the **floor**: they are the same in every dated measurement and every mode. Tap to add, tap an AP to rename it, mark the router, move it, tick its radios (from what was heard near it) or delete it. They are drawn on the plan in every mode and exported in `wiprober-aps.json` beside each measurement (format in [docs/nimwifi-performance.md](docs/nimwifi-performance.md)).
- **Radios of the APs**: nothing to set up when placing them; after the first reading the app **proposes** the radios of each AP (the radios heard strongest nearest to it, a family of MACs going together), and any AP can be edited with a **long press** (rename, router, move, radios chosen from what was heard or typed, delete), before or after measuring.
- **Foreign APs (rogue)**: menu → *Show foreign APs*: the strongest radio that belongs to none of your APs, at every measured point. It needs the APs' radios. wifianalisys has a matching section and map.
- **GPS position** and **colouring points by verdict** are in the measurement settings, and so in the project defaults (they were only in the ⋮ menu). Turning the position on still asks first, after saying what it does.
- The **user guides** (English and Spanish) are rewritten for the 5.1 flow.
- **Photo (with note)** in the menu: camera first, then the usual note with text. Pictures are reduced to 1280 px and JPEG 70 so they only document.
- **Default settings for projects** on the projects screen. A project reads the defaults for every option it has not changed; changing one in the project affects only that project.

## 5.0.0 — 2026-12-17

A major version: **Home mode** to place the nodes of a mesh Wi-Fi, **dated measurements** of a plan, a much **simpler footer**, and a better **scale** step. Existing projects open unchanged: everything new is stored apart from `survey.json` and the manifest, the results format stays version 2 and only gains an optional file (`wiprober-home.json`). Not tried on a device yet: see the release notes.


### Added
- **Home mode**: a guided mode to place the nodes of a mesh Wi-Fi in a house ([user guide](docs/home-mode-guide.md)). The first time a floor is opened you set the **scale** (it can be skipped; it warns when the distance marked is too short for the plan and tells you how big the plan comes out, so you can check it), then choose *Home*, *Analysis · points* or *Analysis · continuous route*, with an optional confirmation before starting (off in the settings). In Home the router is tapped and scanned (the network is learned from the scan), the app asks for readings one ring at a time and recommends a zone and a best spot for the next node, in 5 and 6 GHz, with its confidence. Taps never measure in Home; the button does; a ring can be dragged or dropped. The house limits are optional (drawn only if the guessed area, shown in grey, is wrong). *I placed it* starts a new dated measurement, asks for the same spots again and **draws the comparison on the plan**.
- **Dated measurements** of a floor (menu → *Measurements…*): list, new (the points of the active one come back as pending, at the same exact place), activate, rename, delete, evolution (coverage per measurement) and compare. The comparison is **drawn on the plan**: a smooth change map (green better, red worse, faded away from measured points), each point with its change written on it (`+9`, `−7`, `·`, `✕`), a chip for the band, *Details* for the text and a tap on a point for its dBm. Signal only, with a 5 dB dead band, and it says whether the average change is more than noise. Stored apart, so existing projects are untouched; a switch never loses a measurement even if the app dies in the middle.
- **Evolution as a chart**: menu → *Measurements…* → *Evolution* draws a line chart (one line per band; solid for points, dashed for routes; a gap where it was not heard or not done) with the same figures in text under it, each measurement with its name and note.
- **`wiprober-home.json`** in every measurement of the export (when home mode was used): the network, the nodes with their radios, the limits, which points are home points and what the planner recommended. Each measurement keeps the node layout it was taken with, so two dates can be explained. Points and routes of all modes stay together in the ESX and the results JSON ([format](docs/nimwifi-performance.md)).
- **Export with several measurements**: one zip with a folder per moment in the project's history, `<project>-YYYYMMDDHHMM/`, each with the ESX, `wiprober-performance.json` and the report; with several floors every floor shows the measurement in force at that moment. A project without dated measurements exports as before.
- **Custom signal thresholds**: besides the *Handheld*, *Voice* and *Data* presets, the survey-guide settings offer *Custom* with your own two numbers (weak below / second AP, dBm; `67` is read as `−67`, anything outside −100…−30 is refused). They drive the map colours, the guide, the report verdict and the exported `requirements` (`rssiThresholdDbm`, `secondaryThresholdDbm`, `signalProfile: "custom"`), so the report and `wifianalisys` see the values actually used. Local to the device, like the other guide settings.

### Fixed
- The rings that home mode suggests are no longer saved with the floor (they are derived from the readings): they used to appear as unmeasured points in reports and exports and stayed on a floor you left.
- The scale accepts a decimal comma (`7,5`), as a Spanish keyboard types it.

### Changed
- The report no longer works out the second-AP threshold from the profile's name: it receives the number in force (with no number it uses the preset, as before).
- **Simpler footer.** Three rows and eight controls became one short sentence and three controls: the **mode** chip (*Stop-and-Go ▾* / *Continuous ▾*), the **main action** of the mode (*Start route* / *Stop route*; empty in Stop-and-Go, where tapping the plan measures, as before) and **Undo** as an icon. The mode chip opens one dialog with the mode, what a tap measures (coverage, or coverage plus tests) and the floor summary; a choice applies at once. *Scale* and *Note* moved to the toolbar menu. The Stop-and-Go hint is now one short sentence (*Tap the map to measure there*); how to move a point is in the mode dialog.

## 4.4.1 — 2026-12-10

The first build with the updater. `v4.4.0` was tagged with the Gradle change for the `SELF_UPDATE` switch left out of its commit, so it does not build; it was never released. Everything listed under 4.4.0 is in 4.4.1.

## 4.4.0 — not released

Tagged but never built or released (see 4.4.1).

### Added
- **Updater** (start screen → *Updates*): *Check for updates automatically* — **off by default**, with an explanation and a confirmation when turned on — checks GitHub for a newer release when the app starts (at most once a day, on a network without data limits, never during a project operation); *Check now* works any time. It offers the APK of your own build (release or debug), asks before downloading, checks the file against the SHA-256 published with the release (nothing is offered without it) and the installed app's package, version and signing certificate, and hands it to Android, which asks you to confirm. The choice is local to the device, excluded from backups, and an imported configuration cannot turn it on. The request carries only a generic name. Builds for stores that do not allow it use `-PselfUpdate=false`.

### Changed
- **Privacy policy** and store texts: an *Updates* paragraph (what it contacts, when, what GitHub sees).
- Releases now have a contract the updater relies on: `nimWifi-X.Y.Z[-debug].apk` and a `SHA256SUMS` asset (docs/release-process.md).
- Backups no longer carry the guide/GPS and update choices to another phone (`survey_guide_settings` and `app_update` are excluded).

## 4.3.0 — 2026-12-10

### Added
- **Move a point**: long-press a measured point and drag it to the right place. The point is drawn above the finger so the spot stays visible, turns red if it is too close to another point (and is then refused), and **Undo** puts it back. All its scans, planned position and saved run positions move together and keep their `pointId`. Points imported from an ESX are never moved (the original file is not changed); not while a scan or tests run, nor outside Stop-and-Go.
- **GPS position in the results, optional**: with *Record GPS position* on (survey menu; **off by default**, and turning it on asks first), each Stop-and-Go scan and the start and end of each route record the phone's position (GPS or network provider, the more accurate; Android's own location service, no Google Play Services) in the background, up to ~12 s, without delaying anything. It is written to `wiprober-performance.json` only — `scanPoints` (plan position and `gps` per scan), `gpsStart`/`gpsEnd` on routes and a `site` summary with the most accurate fix — never to the ESX. Without a fix the reading says why (`no_fix`, `location_off`, `no_permission`, `unavailable`); a position is never invented.

### Changed
- **Privacy policy** (in the app, `docs/privacy-policy.md` and the store texts): they said nimWifi never reads GPS; now they say it does not read your coordinates unless you give it the location permission and turn the option on, where they are stored (project and the results JSON you export, not the ESX) and that they never leave your device on their own: nimWifi sends them nowhere.
- To compare points across exports use `pointId`: a moved point changes its `x`/`y`.

## 4.2.4 — 2026-12-01

### Changed
- **Lighter, airier look**: light weights for headlines and text, a large light heading on the start, new-project and file-selection screens, wider screen margins, and project rows separated by a thin line instead of boxed cards (larger thumbnail).
- **Survey screen**: the mode and action selectors are text tabs — grey, with a black 2 dp line under the chosen one — instead of black blocks, and the dock is a full-width bar with a thin line above it instead of a floating card.
- **Follows the system theme**: light is white; dark is pure black (it was very dark grey), with dialogs and menus one step above it so their edge shows.

## 4.2.3 — 2026-11-30

### Added
- **A page before the file picker** that says what to look for: for the floor plan of a new project and for *Add floor* (a PNG or JPG of the whole floor seen from above; WebP and HEIC also work; one image per floor; the scale is set later in the survey) and for *Open ESX or project copy* (an `.esx`, a project copy ZIP or an export ZIP, and what each brings). After the picker, the chosen file is shown with a preview and only **Continue** takes it, so a wrong pick can be changed first. In English and Spanish.

### Fixed
- The iPerf3 control connection is retried (4 attempts, 100 ms) when refused: an iPerf3 server closes its port for a few milliseconds while it handles a connection (such as each latency sample), and a connect in that gap failed the download with `connection_refused` although the server was up.

## 4.2.2 — 2026-11-30

Same app as 4.2.1 with the monochrome style; published as the debug APK (`com.mpedreira.nimwifi.debug`).

### Changed
- **Monochrome style**: black on white (white on near-black in dark mode), flat surfaces with thin lines instead of shadows, square corners, filled-black and 1 dp-outlined buttons, square text fields (grey on hover, blue when focused), flat cards, square dialogs, and the system sans-serif at medium and regular weights. Colour is kept for state (focus, error) and for the map. Selected toggles are inverted (black fill, white text). Applies to every screen through the theme (`values/themes.xml`, `values/colors.xml`, `values-night/colors.xml`); no behaviour changes.

## 4.2.1 — 2026-11-28

Same app as 4.2.0 with the serif «N» icon; published as the release APK (`com.mpedreira.nimwifi`) and the debug APK (`com.mpedreira.nimwifi.debug`).

### Changed
- **App icon, serif «N»**: replaces the 4.2.0 icon with a serif «N» crossed by the signal-coverage blob (green levels, red hot spot), on white, same adaptive geometry.

## 4.2.0 — 2026-11-28

Same app as 4.1.1 with a new icon; published as the release APK (`com.mpedreira.nimwifi`) and the debug APK (`com.mpedreira.nimwifi.debug`).

### Changed
- **New app icon**: a black «N» with a signal-coverage blob (green levels, red hot spot), on a white background. Adaptive icon with the «N» inside the launcher's safe zone (not clipped by circular masks), classic and round icons, and the Play Store image.

## 4.1.1 — 2026-11-28

Same app as 4.1.0, now also as a **release** build: `nimWifi-4.1.1.apk`, package `com.mpedreira.nimwifi`, its own key. It installs side by side with the debug app (`com.mpedreira.nimwifi.debug`, still published); move projects with *Back up project*.

### Added
- **Signed release APK** (package `com.mpedreira.nimwifi`, no `-debug`): the field workflow builds, verifies and uploads it when the `RELEASE_*` secrets are set (own key, optional certificate pin, never the debug key). See `docs/release-process.md`.

## 4.1.0 — 2026-11-28

First stable release of the 4.x line: everything in `4.0.0-rc.1`–`rc.5` below, plus the following (developed as the "RC4" work set, which is not the `v4.0.0-rc.4` build).

### Added
- **Internet server selector**: *Servidor de Internet* offers Cloudflare (automatic location, the observed data centre is shown), four LibreSpeed servers from the official list (Ámsterdam, Fráncfort, Londres · Clouvider; Roma · GARR) with moderate load, and *Personalizado*. The choice is saved by a stable ID; custom URLs are kept when switching; old settings and imported profiles keep their URLs and select the matching option.
- **HTTP 429 handling**: a server limiting requests stops new requests at once, partial bytes are diagnosis only, `Retry-After` is honoured per host and port, other destinations go on.
- **Probar servidor**: a short, bounded, cancellable check of the selected or typed URLs over the test Wi-Fi, never saved with a point. Per URL: proxy configured in Android (none, manual, PAC, unknown) and route observed (explicit proxy, direct, undetermined), HTTP code and cause (407 told apart from 429), also in the point sheet, the report and the JSON.
- **Stop-and-Go with two actions**: *Medir cobertura* and *Cobertura + rendimiento* in the dock; the action travels with the measurement across permission and settings round trips. Planned points keep their ID; points are pending / coverage / performance / failure (badge on the map, counts in the dock).
- **Point sheet**: latest signal of the map network and the latest attempt per service (result, reason, proxy, route, HTTP code), the last valid value with its date when the latest failed, and a collapsible history.
- **Points by verdict**: on the report maps every point is coloured by its verdict (its dBm stays written); in the app, *Colorear puntos por veredicto* (survey menu, remembered) does the same while the coverage gradient stays by signal.
- **Decision report**: every floor/SSID section opens with *Cumple / No cumple / No concluyente* — coverage and second AP always by the signal profile, declared requirements on top — with what remains to be measured and the points with their reasons. Internet servers are identified (provider, city, observed data centre) and kept in separate series.

### Changed
- With a web proxy for the URL, a failed direct TCP check no longer skips the HTTP speed test.
- The profile and its credentials are read off the main thread, once per run; map markers, statuses, coverage and the next point are recomputed only when their own inputs change; the coverage layer and the template thumbnail are drawn in the background (stale results are dropped).
- The report embeds each floor plan once and is written block by block into the export ZIP. `requirements` and `verdicts` are now always in `wiprober-performance.json` (additive: `secondaryThresholdDbm`, `scope`, `inconclusiveReason`, `pending`).

## 4.0.0-rc.5 — 2026-11-27

### Added
- **Bands in the report**: 2.4, 5 and 6 GHz are told apart inside each SSID (per-band summary, *Por banda* column, band and channel next to every AP, band changes marked). Optional `requirements.bands` asks for a minimum signal in one band.
- **Primary network on the map = SSID + band**: the map menu lets you choose an SSID in every band or in one band (2.4, 5 or 6 GHz); the coverage gradient and the point colours use only that network (`guide.band` in the configuration).
- **Inferred AP vendor and model**: from the AP's WPS data, the BSSID's IEEE OUI (registry bundled) or a vendor element, always marked as inferred with its source; per-floor AP inventory in the report and `apInventory` in the export. BSSIDs are never grouped.

### Changed
- Scanning keeps a small summary of what each beacon says about its AP (vendor elements, WPS, advertised name), read from all its elements; the ESX keeps the same 512-byte elements as before.

## 4.0.0-rc.4 — 2026-11-27

### Added
- **Report verdict**: optional `requirements` in `wiprober-config.json` (private iPerf3 minimum download/upload, latency median and p95, sample/ping loss, roaming outage window and losses per floor; no defaults). The report and the export say, per floor and SSID, whether it meets them (meets / does not meet / missing data, with explicit denominators) and which points fail with requirement, value, threshold and `runId`. Without requirements nothing changes.
- **AP names**: an optional BSSID → AP table (`apNames`, or `ap-names.csv` in the configuration ZIP) shows AP names next to BSSIDs in the report and adds them to the export. Display only: nothing is inferred or merged.

## 4.0.0-rc.3 — 2026-11-27

Fixes over `v4.0.0-rc.2` (not tagged yet).

### Fixed
- **Field build**: the APK identity check read the package from the wrong `name=` field and failed with `Package 16`. It now lives in `scripts/verify-apk.sh` (anchored parsing, any `aapt`/`apksigner` failure fails the step) with regression tests in `scripts/test-verify-apk.sh`.
- **Active tests never start on an unchecked Wi-Fi**: without a network from the check (no Wi-Fi, or the check could not run) no other network is chosen silently; a Wi-Fi that appears meanwhile goes through the check and decision first (`network_changed`, `unchecked`), and without Wi-Fi nothing is sent and the reason is recorded.
- **Drafts from rc.1 resumed with another probe** keep the original target and interval of their old probes (method `unknown`); stretches without probes stay without one.
- **Report floor totals** count every event of the floor in scope once, by its identity, also events of SSIDs without a section; two independent identical events count as two.

## 4.0.0-rc.2 — 2026-11-27

Fixes over `v4.0.0-rc.1`.

### Fixed
- **Restore and replace** can no longer lose the project if Android kills the app midway: each restore keeps a journal (`prepared` → `parking` → `installed`), the original is kept until the installed copy opens, and an interrupted restore is finished or rolled back on the next start (idempotent). `.deleting-*` is only used by explicit deletion.
- **Route drafts** are saved while the roaming probe keeps sending samples: a first draft when the route starts, then at most every 5 s while it changes (the 1.5 s debounce could be postponed for ever). A route saved or discarded is never brought back by a late write.
- **Active tests run on the Wi-Fi the technician approved**: the run is bound to that network and revalidated before any traffic; if it is gone or replaced nothing is sent (`network_changed`) and a new decision is asked. AP changes inside the same network are still recorded. Runs export the network they were really bound to (`networkId`).
- **Roaming**: each route stretch keeps the probe it used (method, target, alias, interval); a route resumed with another probe exports one log per probe (`stretch`) instead of mixing them. Drafts from before show the method as unknown. ICMP `avgRttMs` is the echo's `time=` (not the `ping` process duration, now `avgAttemptMs`); a `ping` that cannot run is `probe_error`, not a lost probe.
- **Report**: roaming events without any SSID are shown once under «SSID desconocido» (also on floors without active tests) and the floor total counts each event once.
- A connection opened after a phase deadline is closed at once instead of blocking until its read timeout (the rc.1 field build failed on this in CI).

## 4.0.0

### Added
- Point sheet: tap a point → *View results* shows its scans and every test run with values and errors.
- *Skip point* in the test progress dialog (the run is recorded as skipped by the user).
- Configuration screen: roaming probe, network tests, HTTP scripts and credentials (names only); import a JSON, HAR or configuration ZIP; export the current configuration without credential values.
- Configuration ZIP (`wiprober-config.json` + `.har` files) with `_comment` keys; commented example in `docs/examples/`.
- Signal profiles (handheld, voice, data) with the same thresholds as the wifianalisys report.
- Opening ESX files, nimWifi export ZIPs (their ESX is imported) and configuration files from other apps.
- Foreground service while a Continuous track or active tests run, so they continue with the screen off.

### Changed
- Spanish and English interface (English is the default).
- Version scheme: semantic versioning (`vX.Y.Z` tags, `-rc.N` test builds); versionCode `X·10⁶ + Y·10⁴ + Z·100 + slot` with slot = RC number or 99 for the stable release, so `4.0.0-rc.N` < `4.0.0` (4000099) < `4.0.1-rc.1`.
- Field workflow (`field-build.yml`): builds and verifies the tag's exact APK (package, version, source SHA, APK SHA-256, signer), runs the iPerf3 integration test against a real iperf3, builds the R8 variant and keeps development and field-channel APKs apart. It does not publish.
- Project copy (*Back up project*) and restore; analysis ZIPs open as *Import ESX only*.
- About: description, build identity and links to nimWifi and to WiProber.
- Autosave runs outside the survey screen, retries and warns when saving keeps failing.
- Active tests, roaming and template import moved out of the survey screen code.

### Fixed
- ICMP ping now binds to the Wi-Fi source address (binding to the interface name needs a privilege apps do not have).
- A slow or failing DNS no longer slows the roaming probe; the attempt is recorded as `resolution_failed`.

## 3.0.0-throughput.5 — 2026-11-26

First nimWifi build: rename from WiProber, audit blocks 1–6 (measurement network, saved and cancellable runs, roaming time base, HAR and credential hardening, point reuse and per-SSID report, build identity), crash fix for the first active test, survey-guide grid.
