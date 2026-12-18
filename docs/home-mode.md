# Home mode — design

> **Reconfigure my access points (5.x, experimental).** Home also offers moving one of the APs already placed. It reuses this planner's model (a path-loss fit per band, the residuals of the readings) and is bound by its limit: the residuals were fitted on the *joint* signal of all the APs, so the contribution of one AP cannot be taken out cleanly. The estimate is therefore deliberately conservative and rough: where the AP is not the expected strongest, removing it changes nothing; where it is, the other APs give their path loss plus only the negative part of the residual (a wall already seen is kept, a lucky reading is not credited); from its new place the AP is predicted by path loss less a margin, because the walls there are unknown. An AP heard in too few readings is never moved. There is no model of walls, materials or obstacles, and no radio simulation: the answer is a hypothesis to check by measuring, and it is only called validated after the same spots were measured again and compared on the physical points in common. See the user guide.

> **Revised in 5.1.** The flow below was written for 5.0. Since then: the APs are placed apart from Home (*Place the APs*, shared by every measurement and mode); Home no longer marks the router or places nodes, it measures and recommends; *I placed it* became *Place the recommended AP*; the comparison left Home for the main menu and pairs points by distance when they are not the same spot; later measurements reuse the previous spots; and, without the house outline, the readings asked for are a reasonable minimum so the walk across a big plan ends. The up-to-date user flow is in [home-mode-guide.md](home-mode-guide.md).

> How to use it: [home-mode-guide.md](home-mode-guide.md) (Spanish: [home-mode-guide.es.md](home-mode-guide.es.md)). This page is the design and where the work stands; the screens are written and tested on the JVM but **not yet run on a device**.

A guided mode that helps place the nodes of a mesh Wi-Fi in a house: upload a floor plan, mark the
scale and the main router, measure where the app asks, and get a recommendation for the **next** node.
For a second node, run it again with two nodes in place.

## Goals and non-goals

**Goals (v1)**
- One floor, one household, one person with one phone.
- **5 and 6 GHz** are planned together (the modern modes); 2.4 GHz is not planned in v1.
- Guided: the app says *where* to measure and *what is missing*; the user can move or drop any suggested spot.
- A recommendation for **one** additional node per run, shown as a **zone** on the plan with its confidence, never as a false-precision pin.
- A first-class guard against meaningless measurements (see *Screens*), without a confirmation per point.
- Everything that decides something is plain Kotlin with no Android types, tested on a JVM with simulated houses.

**Non-goals (v1)**
- Several floors (slabs attenuate far more than walls; later, per floor).
- Predicting throughput, or reading the real backhaul link between mesh nodes (Android cannot see it).
- A wall/material model. Walls are learned indirectly from the readings, not drawn.
- Professional design (AP height, antenna patterns, rack shadows). The same mechanism can still point out a *shadow zone* in a warehouse, but the position of a support AP there is only indicative.

## What exists and is reused

| Need | Already in the app |
|---|---|
| Plan, pixels↔metres | `FloorScalePolicy`, floor scale in `SurveyScreenState.metersPerUnit`, `scaleButton` / calibration mode |
| Suggested spots the user can move | `PlannedPoint` (hollow rings, keeps `pointId`), `PointMover` |
| Coverage samples (x, y, best RSSI per SSID/band) | `SurveyGuide.coverageSamples`, `CoverageSampleCache` |
| Signal thresholds | `SignalProfile` (`pda` −67/−72 is the default; home mode uses its own default, see *Parameters*) |
| Verdict / report | `Requirements`, `SurveyReport` (home mode adds nothing to the ESX in v1) |
| Undo | the existing last-action undo |

## The flow

The screen of a project goes through the same short sequence in every mode, and **what is chosen on the early screens applies to every point afterwards**:

1. **Plan** — import an image or an ESX (existing flow).
2. **Scale** — mark a known distance (existing calibration). **It can be skipped.** Without it the app uses the assumed scale it already uses for exports, and says so: the physics of the model (how fast the signal falls with distance) does not depend on the scale, but the geometry does (how far apart readings are asked for, the guessed area, the zone drawn in metres). In home mode a banner reads *Distances are approximate: no scale*, and the confidence label is lowered.
3. **Mode and measurement settings — one screen**, chosen once per project and changeable from the footer. The modes are a flat list, each with its own bottom part:
   - **Home** — guided, point by point (the planner above). Static points only, no choice: the planner and the before/after comparison need exact positions (a continuous walk interpolates them by time) and the same physical point each time.
   - **Analysis · points** — free stop-and-go, as today.
   - **Analysis · continuous route** — free route, as today.
   Below the modes, the settings every later point uses: network (SSID) and band, signal thresholds. They are set here, once, not on each measurement.
4. **Start** — one confirmation (*"The app will ask for N readings…"* in Home; a short *Ready to measure* in Analysis). It can be turned off in the settings (*Ask before starting*), and the dialog itself carries *Don't ask again*.
5. **Work** — the measuring UI of the chosen mode (the part that is most UI). In Home: router, measure, result.

The mode lives in the **footer of the survey screen** as a selector under the map, not as a row of action buttons: switching mode there changes only the actions above it, never the data (points, scans and measurements are the same in every mode). *Validate my mesh* is not a mode: it needs two measurements, so it is a step inside Home (*I placed it: check*) and the evolution view. While home mode is unfinished it stays behind a setting that is off by default; the setting goes away when it ships.

Home mode, step 5 in detail:

a. **Outline — optional, not a step.** Drawing the limits of the house is a chore, so nothing asks for it. Without it the planner takes the house to be what has been measured (see *The house without an outline*). It is offered from the floor menu (*House limits…*), and a hint on the result screen shows the area it assumed, so the user draws the outline only if that guess is wrong. When drawn, it also lets them mark parts to leave out (a light well, a staircase).
b. **Router** — tap the main router on the plan. The network is the one chosen in step 3; the AP's BSSIDs, per band, are the strongest ones heard at that spot, in a short list the user can correct.
c. **Measure** — the app shows *one* active ring at a time (the next suggested spot). The user can drag it, or tap *Can't measure here* and the plan is recomputed. *Measure here* scans at the ring.
d. **Result** — the recommended zone for the next node, the predicted coverage before/after, a confidence label, and what to do next (*place it, then measure two or three spots near it to verify*).

A run with two nodes in place starts by marking both nodes and runs the same way.

## Validate my mesh (before / after)

Once a node is placed, this step answers *did it help, and where did it get worse?* It uses measurements the app already knows how to take, and needs no planner:

- **How the "before" exists.** Measuring again at a point keeps its `pointId` and leaves the earlier scan untouched (see `docs/point-templates.md`), so the app already holds, per point, the readings from before and after. What delimits "before" and "after" is a **measurement** (see *Dated measurements*): any two of them can be compared, by default the latest against the one before. Points measured in only one of them are listed as *not comparable*.
- **Per point, per band (5 and 6 GHz):** change in the strongest signal; a **dead band of ±5 dB** counts as *same*, and whether it crossed the coverage threshold (*now covered* / *no longer covered*; a crossing inside the dead band is noise and is not reported). Why 5 and not 3: two scans of one unchanged spot differ by several dB on their own (about 3.5 dB standard deviation with a 2.5 dB scan noise), so a ±3 dB band flags many unchanged points. Measured in the simulated flats (8 houses measured twice, nothing changed, 2.5 dB scan noise assumed, not measured on a real phone): ±3 dB flagged 31 % of the points as changed, ±5 dB 10 %, and the mean change was never significant (0 of 16 band-cases). Individual points are noisy; the **mean change over the points is not** (its standard error shrinks with their number), so the summary also says whether the average change is distinguishable from noise.
- **Summary:** points improved / same / worse, coverage % before and after per band, the worst regressions first, and an interpolated change map where each area is shaded only as far as measured points support it (faded beyond ~3 m from any point).
- **Which node serves each point.** With the nodes and their BSSIDs marked, the summary says which node is now the strongest at each point, so a new node that serves nothing is visible at once.
- **Signal only.** Speeds towards the Internet are not compared: they depend on the provider, the server and the hour as much as on the Wi-Fi, and would blame or credit the mesh for what it did not do. A later version could compare only a test against a server inside the house.
- **Close the loop with the planner.** If the node was placed after a recommendation, the result also shows *predicted vs measured* coverage per band. That tells the user how far to trust the next recommendation, and is the only honest way to validate the model on a real house.

**Why it can get worse.** A new node changes which AP the phone prefers and can steal a point from a stronger node that was further away; and the user holds the phone differently. The summary lists these as *worse*, never hides them, and warns that the comparison is only fair with the same phone, the same SSID and bands, and similar time of day.

**Where it fits.** It is independent of the planner and the screens of home mode: the comparison is plain Kotlin over two lists of scan points (`MeshComparison`), testable on the JVM with the same simulated houses (place a node in the simulation, re-measure, and check the verdict). It can be built and shipped before the rest of home mode, behind the same setting.

## The house without an outline

Limits are an **attribute of the floor (the plan), not of a measurement**: walls do not change between dates, so the outline and the excluded parts are stored once with the plan and every measurement uses them. Drawing them once is enough, and the first measurement does not need them.

When there is no outline the planner decides by itself:
- **The house is what has been measured**: cells near a reading or a node count for coverage percentages and for where a node may go; the empty parts of the image are never counted as uncovered house. "Near" follows how far apart the readings are: 0.8 × their median nearest-neighbour distance, between 1.5 and 3.5 m (a walk is dense, spot readings are metres apart).
- **Readings are asked for near what is already measured** (within 10 m), so the walk grows outward from the router and does not send the user into the neighbour's flat. A reading outside can always be dropped (*can't measure here*).
- With an outline drawn, none of this applies: the outline says where the house is.
- **How good the guess is, on a real flat** (11 × 34 m, the plan's outline taken as the truth, overlap measured as intersection over union): 0.76 with the dense walk at 1.5 m, 0.69 / 0.60 / 0.64 with readings thinned to 2 / 3 / 4 m apart. With only 8 spot readings it falls to about 0.4–0.5: with so few the area is a rough hint. The first version of this rule used 3.5 m everywhere and scored 0.53 (it counted almost twice the real area, mostly the strip outside the walls); the real data showed it, the simulated houses did not.
- **What the guess cannot do:** it cannot tell a room nobody walked into from a room that is not house, nor find a light well or a staircase that the walk crosses. A drawn outline with holes fixes both, once, for every measurement.
- The sizes the gates ask for are still taken from the whole image, never smaller, so a small flat in a big image is asked for more readings than it may fit; drawing the outline caps them.

## Dated measurements: the evolution of a plan over time

A house changes (a node moved, a node added, a wall repainted with something metallic) and the owner wants the **evolution**, not just the last state. Faking new floors for each date would duplicate the plan and break every comparison (a floor is a different place to the app and the reports). Instead, a floor keeps several **dated measurements** on the same plan.

- **A measurement** = a date, an optional name (*With node 3 in the hall*), and the readings taken while it is the active one. It can also carry the **layout** it was taken with: the node positions and their BSSIDs, and a free note. The layout is what makes two measurements comparable and explains a change.
- **One is active**; new scans and tests go to it. The others are history: visible, comparable, read-only unless the user unlocks one.
- **New measurement** (floor menu): date (today by default), name, and *copy the points of the last one as pending* (on by default). Measuring the **same spots** is what makes the comparison meaningful; the copied points keep their `pointId`, so they are the same physical points.
- **Evolution view:** a timeline with coverage % per band for each measurement (and per point: a small trend), and a picker of any two to compare with *validate my mesh*.
- **Existing projects** load with one implicit measurement holding everything they already have; the new field is additive and old files are unaffected.
- **One file per measurement, named with its date and time.** An Ekahau project cannot hold the same floor several times, so exporting writes one `.esx` (with its `wiprober-performance.json`) **per measurement**, named `<project>-YYYYMMDDHHMM`. Ekahau sees them as different projects and the user keeps them all; `wifianalisys` already compares two of them. *Export* offers the active measurement or *all measurements* (one file each); each file is exactly what an export is today. The app's own project file and backup keep all of them. (The report already knows how to take only the runs of a time interval, `fromMs`..`toMs`, which is the same idea.)
- **Cost:** every measurement keeps its scans, so a project grows with each one; for a house this is small, and the project-size limits already in the app apply.

## Screens

**Style:** the app's current one, minimalist: monochrome, hairlines (`nw_hairline`), square corners, uppercase tracked buttons, pure black in dark mode. Colour only for what it means (better / worse / same, covered), always with an icon or text too. Strings in Spanish and English like the rest of the app. Nothing is taken from any brand.

**Step bar replaces the dock in home mode.** `stopAndGoModeButton`, `continuousModeButton`, `measurePerformanceButton`, `addNoteButton` are hidden. What remains: *Back*, one primary button whose label and enabled state follow the step, and *Undo*. The status line above says what the primary button does now.

**Guarding against a false measurement — without confirming each point**
- *Measure here* exists **only** in the Measure step, is enabled only with an active ring, and the active ring is the only tappable target of that step. A stray tap on the plan does nothing in that step.
- A scan that fails or finds nothing becomes **pending** at that ring (not a reading), the ring stays active and the status says why. It never enters the model.
- *Undo last measurement* is always visible; undoing re-activates that ring.
- The model rejects clear outliers (see *Quality gates*) and tells the user which ring to repeat.

## The model

Pure functions in a new `HomePlanner.kt` (no Android imports), fed by `CoverageSample`s and the plan.

**Inputs:** plan size and `metersPerUnit`; node positions (`HomeNode(x, y, bssids, wiredBackhaul)`); readings `(x, y, rssi per BSSID)` for 5 and 6 GHz. One scan gives every band at once, so planning two bands costs no extra readings.

**Signal model.** One model **per band** (6 GHz drops faster than 5 GHz, so each has its own `n` and `P0`). For each node `k` and band: `rssi(d) = P0_k − 10·n·log10(max(d, 1 m)) − W(x, y)`.
- With one node: fit `P0` and the exponent `n` by least squares on the readings of that node's BSSIDs. Walls are not modelled; their effect lands in `n` and in the residuals.
- Residuals are interpolated over the plan (inverse-distance weighting, radius ≈ 3 m, falling back to 0), so a wall that clearly costs 10 dB in one direction is not averaged away.
- With two or more nodes: fit `n` jointly on all nodes' readings and one `P0` per node. The model for each node is then constrained from several directions, which is why the third recommendation is better than the second.
- The best predicted signal at a cell is the maximum over nodes, per band.
- A band is used only if it passes the gates below. If the phone heard no 6 GHz network (no 6 GHz radio on the AP, or a phone without 6 GHz scanning), the band is left out and the screen says so; it is never guessed.

**Where to measure (reading positions).** Greedy selection over a grid (the `SurveyGuide` grid, cell ≈ 1 m):
- spread over **distance** from the node(s): at least 3 log-spaced distance bands;
- spread over **direction**: at least 4 sectors around the node;
- at least one reading **behind each large change** the first readings reveal (a sudden drop > 8 dB between close points marks a wall; the next suggestion lands on the far side);
- minimum spacing ≈ 2 m, never closer than 1.5 m to a point already measured;
- targets 8–14 readings for the first node, fewer when more nodes already constrain the model.
Suggestions are `PlannedPoint`s (with a batch id so *Undo* removes a whole suggestion set) and are replanned whenever the user moves, drops or measures one.

**Where to place the next node.** Candidates on the grid inside the plan. A candidate is valid only if its **backhaul** is good: the model's predicted signal from the nearest existing node at that position ≥ the band's backhaul minimum (a mesh node placed on a weak link makes everything worse). The backhaul is checked on the band the user says it uses (default: the band the node's client radio shares), which is an approximation when the mesh has a dedicated backhaul radio. With a **wired backhaul** the constraint is dropped and only coverage decides; the model and the readings are the same, so it changes where the zone lands, not how it is computed. Among valid candidates, maximise the area that moves from below the band's coverage threshold to at or above it, **summed over the planned bands** (each band's gain is normalised by the area it can still gain, so 6 GHz, which is usually the binding band, is not drowned by 5 GHz). The recommendation is the **set of candidates within 90 % of the best score**, drawn as a zone, with the best one marked.

**Quality gates.** The minimums are capped by what the house allows (a 6 × 5 m flat has nothing 6 m from the router, so 3 distance bands are impossible there; a closet fits fewer readings two metres apart), never below 3 readings. The result is withheld, and the app asks for specific readings, until, **for each planned band**: ≥ 8 readings with that band, ≥ 3 distance bands, ≥ 4 sectors. A band that does not pass is shown as *not enough data* and is left out of the objective. Confidence is shown from the model's leave-one-out RMSE: ≤ 5 dB *good*, 5–8 dB *medium*, > 8 dB *low — measure these spots*. A reading more than 2.5 σ from the fit is flagged as a probable outlier, never deleted.

## What the result screen says

- "Estimate, not a simulation: it learns from your readings. The first recommendation is the least precise; with two nodes in place it improves."
- Predicted coverage % before and after, **per band** (5 and 6 GHz), the zone, the confidence label of each band.
- "Place the node, then measure 2–3 spots around it and recalculate" (this is the verification step).
- For a warehouse-like use, shadow zones are listed from the **measured** points; the placement of a support AP carries an explicit "indicative" label.

## Data and persistence

- Home-mode state (`HomeSession`: router/node markers, chosen SSID and band, thresholds, suggested points batch) is a new, optional, **additive** field per floor in the app's project JSON; old projects load unchanged and ignore it.
- Readings are ordinary scan points with a `pointId`, so they appear in the normal map, report and ESX export; the planner reads them like any other sample.
- Nothing from home mode is added to the ESX or to `wiprober-performance.json` in v1. If it is later, it will be additive and versioned like `apInventory`.
- Included in project backups (it is project data); excluded from nothing else.

## Testing without a phone

- **Simulated houses**: a small generator builds a floor (rooms, walls with 3–12 dB each), places nodes, simulates RSSI with per-reading noise (σ ≈ 3 dB), and samples at the positions the planner asks for.
- **Properties**: spacing and count limits hold; suggestions never land outside the plan or on a dropped spot; replanning after moving a point never returns the old one; the recommendation never has a backhaul below the limit.
- **Quality**: for a set of fixed seeds, the coverage gained by the recommended zone is at least 80 % of what a brute-force search on the ground truth finds; with two nodes in place, the result is at least as good as with one for the same house.
- **Gates**: with too few readings or too little spread, the planner returns *need more readings* with positions, and never a recommendation.
- **Guard rails** (`MainViewModel`-level, JVM): *Measure here* is a no-op outside the Measure step; a failed scan leaves the ring pending; undo re-activates it.
- UI tests follow the existing pattern (state/presenter functions, as `presentSurveyControls`), no instrumented tests in v1.

## Work order and where it stands

**Nothing is released until all of it is done.** Everything below compiles and its logic is tested on the JVM (simulated houses, the real view model, a real flat once); **no screen has been run on a device.**

0. **Editable thresholds** (all modes) — done.
1. **Model and planner** — done.
1c. **Mesh validation** (`MeshComparison`, `MeasurementReport`) — done and **drawn on the plan**: a smooth change map (green better, red worse, faded away from measured points), each point with its change written on it (`+9`, `−7`, `·`, `✕`), the band as a chip, *Details* for the full text, a tap on a point for its dBm before and after.
1d. **Dated measurements** — done: store (crash-safe), *Measurements…* in the menu (list, new with the points copied as pending, activate, rename, delete, evolution, compare), the switch archives → saves → commits.
2. **Session state and step machine** — done.
3. **Screens** — done, unrun: footer (one sentence, three controls), mode dialog with *Home*, first-time flow (**scale first**, skippable, with a warning when the reference is short and the size of the plan to check it; then the mode; then the optional confirmation), taps and the main button in Home, the active ring (it can be dragged), the zone and the assumed area on the plan, the result dialog, *I placed it* → new measurement → the same spots again → comparison on the plan, optional house limits.
4. **Export** — one zip with a folder per moment of the project's history when any floor has several measurements (`<project>-YYYYMMDDHHMM/` with the ESX, `wiprober-performance.json` and the report); each floor shows the measurement that was in force at that moment; a project without dated measurements exports as always. `wifianalisys` reads it (`--evolucion`).
4b. **Evolution and the analyser** — the evolution is a line chart (points solid, routes dashed, a gap where nothing was heard) with its text under it; each measurement keeps the node layout it was taken with; every measurement folder (and a single-measurement zip) carries `wiprober-home.json` when home mode was used, and `wifianalisys` reads it (exact AP names from the nodes, node scans left out of the coverage, forecast against what came out, AP heat maps).
5. **Multi-floor review** — floors are independent: each has its own scale, session, limits and measurements. Fixed on review: the suggested rings were being saved with the floor (they are derived data and are not saved now); home mode now lets go of the floor it leaves before the next one loads; the export follows each floor's own history. Home mode plans **one floor at a time**: on another floor, mark a node that is already on it.
6. **What is still open:**
   - Instrumented tests for the new screens (the existing ones were adapted; they compile but were not run).
   - The mesh network is learned from the router's scan, not asked on a screen of its own.
   - Readings the model finds far from what it expects are detected but **not shown**.
   - 6 GHz needs a phone that reports it; without data it is left out (said on screen).
   - Russian strings.

## Thresholds: global settings, editable, for every mode

Home mode adds no thresholds of its own. All signal thresholds become **editable defaults in the settings**, and the same values drive the map colours, the survey guide, the report verdicts and home mode:

- **Coverage (primary) and second-AP signal**: from the fixed `SignalProfile` presets (`pda` −67/−72, `voz`, `datos`). **Done (step 0, branch `umbrales-editables`):** a *Custom* profile with two editable numbers, applied everywhere the signal is read through `SignalThresholds`. They are **global, not per band**: one pair for every band. Per-band values would need the report and `SsidCoverage` (which judge all bands of an SSID together) to take a threshold per band, and `Requirements.bands` already covers a stricter minimum for one band; home mode starts with the global pair and adds per-band values only if a real house shows 6 GHz needs its own.
- **Backhaul minimum**: new, used only by home mode, so it is added with home mode, not before.
- The exported `requirements.rssiThresholdDbm` / `secondaryThresholdDbm` already carry the values in force, so the report and `wifianalisys` (which warns when its thresholds differ from nimWifi's) stay consistent without a format change.
- Stored with the other device-side survey-guide settings (`SurveyGuideSettings`, `SurveyGuideSettingsDialog`); they are not part of the project and not backed up, like the GPS and updater settings.

Starting values to validate with real houses:

| Parameter | Start | Note |
|---|---|---|
| coverage / second AP | −67 / −72 dBm | the `pda` profile; editable (custom), one pair for all bands |
| backhaul minimum | −62 dBm | added with home mode, editable |
| grid cell | 1 m | reuse `SurveyGuide` limits |
| min readings / bands / sectors | 8 / 3 / 4 | gates, per band |
| confidence RMSE | 5 / 8 dB | *good* / *medium* / *low* |
| noise in tests | σ = 3 dB | |

## Decisions taken

- **Identifying a node's BSSIDs**: at a marked node position, the strongest BSSIDs per band are proposed as that node's, in a short list the user corrects. To confirm with a real two-node house.
- **Bands**: 5 and 6 GHz planned together, per band, as above.
- **Wired backhaul**: a per-node option that removes the backhaul constraint; default wireless.
- **Where people are**: not in v1; every cell weighs the same. Revisit after the first real run.

## Open questions

1. **6 GHz on the phone.** Needs a phone whose Wi-Fi scanning reports 6 GHz. Home mode should say clearly, before *Start*, if no 6 GHz network is being heard, and plan 5 GHz alone.
2. **Dedicated backhaul radios.** On a tri-band mesh the backhaul may use a band the clients never see. v1 checks the backhaul on the band the user picks, with the readings of the clients' radios; confirm with a real tri-band system that this is a good enough proxy.

## What the simulated houses show (step 1)

`HomePlannerTest` builds 14 × 9 m flats with walls of 6–9 dB (x1.3 at 6 GHz), noisy readings (σ = 2.5 dB), follows the planner's own requests and judges its recommendation on the **true** signals:

- Gain of the recommended position vs the best a brute-force search finds on the truth (valid links only): **0.96–1.00 on 7 of 8 houses, 1.13 on one** (above 1 because the planner may pick a spot whose true link is a little under the minimum; the test also checks the predicted link is never below it).
- Mean leave-one-out error: **4.6 dB with one node, 4.1 dB with two**, as the design expected.
- A wired node is never put closer than a wireless one; a covered house gets *no extra node needed*; a band nobody hears is left out and named.
- These are simulated houses with the same physics the model assumes (log-distance plus walls). They show the planner is coherent and that the gates and the flow work; **they say nothing yet about how well it does in a real house**, where the first real run will tell.

Built beyond the first draft: `HomeInput.blocked` (spots the user dropped are never suggested again), `HomeFloor.outline`, `HomeRecommendation.linkDbm` (the predicted link to show on the result), `GateNeeds` (gates capped by the house).

## A first real run (an 11 × 34 m flat, 129 walking scans, a three-node mesh)

The planner was run on a real export (not committed: it is a private house) with 5 and 6 GHz readings of a three-node tri-band mesh, node positions estimated from where each node's radios were strongest.

- **It works on real data:** gates reached, 5 and 6 GHz both used, leave-one-out error 4.5–6.9 dB (*good*/*medium*), 2–5 probable outliers flagged per band, no failure.
- **It finds the real weak spot.** With a node at each end of the flat, the measured signal in the middle was −65 to −78 dBm, and the planner recommended a fourth node in the middle (a zone about 7.5–19.5 m along the flat; with the three nodes in place, coverage goes 78 % → 99 % at 5 GHz and 87 % → 100 % at 6 GHz by its own prediction).
- **What it does not show:** no independent check. There is no "right answer" for this flat: the node the owner thought they had put in the middle turned out to be a mislabel on the plan, so a match with it would have meant nothing. The prediction is the planner's own; only placing a node and measuring again will tell.

What the real flat taught the design:
1. **The outline needs holes.** A rectangle counted the light well and the stairs/lift as house, and the best *pin* fell inside the light well. `HomeFloor.holes` now excludes them everywhere (suggestions, coverage percentages, candidates). The *Outline* step must let the user mark such areas too (a second polygon to exclude).
2. **A pin is not enough, a zone is.** The best spot can be unusable for a reason the plan does not show; the zone gives the user several valid places to choose from.
3. **Walking readings are approximate.** Positions of a continuous walk are interpolated by time between the tapped waypoints; a node's position estimated from them is good to a few metres. Home mode measures at exact points ("Measure here"), which is better than this data.
4. **Node positions must be marked by the user** (as designed), not estimated: the estimate was good here, but only because the walk passed near each node.
