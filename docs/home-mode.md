# Home mode — design (draft, nothing implemented yet)

A guided mode that helps place the nodes of a mesh Wi-Fi in a house: upload a floor plan, mark the
scale and the main router, measure where the app asks, and get a recommendation for the **next** node.
For a second node, run it again with two nodes in place.

## Goals and non-goals

**Goals (v1)**
- One floor, one household, one person with one phone.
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

Entry: a setting (*Home mode*, off by default) adds *Home* to the project hub; the survey screen then uses the step bar below instead of the dock.

1. **Plan** — import an image or an ESX (existing flow).
2. **Scale** — mark a known distance (existing calibration). Blocks everything after it if missing.
3. **Router** — tap the main router on the plan. Pick the network (SSID, and band 5 or 6 GHz by default) from the SSIDs heard at that spot; the AP's BSSIDs are the strongest ones heard there.
4. **Start** — one confirmation: *"The app will ask for N readings. Walk to each ring and tap Measure."* This is the only confirmation of the run.
5. **Measure** — the app shows *one* active ring at a time (the next suggested spot). The user can drag it, or tap *Can't measure here* and the plan is recomputed. *Measure here* scans at the ring.
6. **Result** — the recommended zone for the next node, the predicted coverage before/after, a confidence label, and what to do next (*place it, then measure two or three spots near it to verify*).

A run with two nodes in place starts at step 3 (mark both nodes) and runs the same way.

## Screens

**Step bar replaces the dock in home mode.** `stopAndGoModeButton`, `continuousModeButton`, `measurePerformanceButton`, `addNoteButton` are hidden. What remains: *Back*, one primary button whose label and enabled state follow the step, and *Undo*. The status line above says what the primary button does now.

**Guarding against a false measurement — without confirming each point**
- *Measure here* exists **only** in the Measure step, is enabled only with an active ring, and the active ring is the only tappable target of that step. A stray tap on the plan does nothing in that step.
- A scan that fails or finds nothing becomes **pending** at that ring (not a reading), the ring stays active and the status says why. It never enters the model.
- *Undo last measurement* is always visible; undoing re-activates that ring.
- The model rejects clear outliers (see *Quality gates*) and tells the user which ring to repeat.

## The model

Pure functions in a new `HomePlanner.kt` (no Android imports), fed by `CoverageSample`s and the plan.

**Inputs:** plan size and `metersPerUnit`; node positions (`HomeNode(x, y, bssids)`); readings `(x, y, rssi per BSSID)` for the chosen band.

**Signal model.** For each node `k` and band: `rssi(d) = P0_k − 10·n·log10(max(d, 1 m)) − W(x, y)`.
- With one node: fit `P0` and the exponent `n` by least squares on the readings of that node's BSSIDs. Walls are not modelled; their effect lands in `n` and in the residuals.
- Residuals are interpolated over the plan (inverse-distance weighting, radius ≈ 3 m, falling back to 0), so a wall that clearly costs 10 dB in one direction is not averaged away.
- With two or more nodes: fit `n` jointly on all nodes' readings and one `P0` per node. The model for each node is then constrained from several directions, which is why the third recommendation is better than the second.
- The best predicted signal at a cell is the maximum over nodes.

**Where to measure (reading positions).** Greedy selection over a grid (the `SurveyGuide` grid, cell ≈ 1 m):
- spread over **distance** from the node(s): at least 3 log-spaced distance bands;
- spread over **direction**: at least 4 sectors around the node;
- at least one reading **behind each large change** the first readings reveal (a sudden drop > 8 dB between close points marks a wall; the next suggestion lands on the far side);
- minimum spacing ≈ 2 m, never closer than 1.5 m to a point already measured;
- targets 8–14 readings for the first node, fewer when more nodes already constrain the model.
Suggestions are `PlannedPoint`s (with a batch id so *Undo* removes a whole suggestion set) and are replanned whenever the user moves, drops or measures one.

**Where to place the next node.** Candidates on the grid inside the plan. A candidate is valid only if its **backhaul** is good: the model's predicted signal from the nearest existing node at that position ≥ `backhaulMinDbm` (default −62 dBm on 5 GHz; a mesh node placed on a weak link makes everything worse). Among valid candidates, maximise the area (cells, weighted by distance to where people are, if known later) that moves from below `coverageMinDbm` (default −67) to at or above it. The recommendation is the **set of candidates within 90 % of the best score**, drawn as a zone, with the best one marked.

**Quality gates.** The result is withheld, and the app asks for specific readings, until: ≥ 8 readings, ≥ 3 distance bands, ≥ 4 sectors. Confidence is shown from the model's leave-one-out RMSE: ≤ 5 dB *good*, 5–8 dB *medium*, > 8 dB *low — measure these spots*. A reading more than 2.5 σ from the fit is flagged as a probable outlier, never deleted.

## What the result screen says

- "Estimate, not a simulation: it learns from your readings. The first recommendation is the least precise; with two nodes in place it improves."
- Predicted coverage % before and after, the zone, the confidence label.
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

## Work order

Each step is shippable behind the setting, off by default.

1. **Model and planner, JVM only**: signal fit, residual interpolation, reading-position selection, placement, gates, and the simulated-house tests. No UI.
2. **Session state and step machine**: `HomeSession`, the step transitions and their guards, as pure state with tests. Still no UI.
3. **Screens**: step bar replacing the dock, router and node marking, active-ring flow, result overlay (zone and before/after).
4. **Verification and second run**: marking placed nodes, identifying a node's BSSIDs at its position, recalculation with two nodes.
5. **Polish**: strings (Spanish and English), result wording, CHANGELOG, user doc.

## Parameters (starting values, to validate with real houses)

| Parameter | Start | Note |
|---|---|---|
| `coverageMinDbm` | −67 | same as `pda`; home mode will offer −65 / −67 / −70 |
| `backhaulMinDbm` | −62 (5 GHz) | wireless-backhaul margin; wired backhaul (a later option) removes the constraint |
| grid cell | 1 m | reuse `SurveyGuide` limits |
| min readings / bands / sectors | 8 / 3 / 4 | gates |
| confidence RMSE | 5 / 8 dB | *good* / *medium* / *low* |
| noise in tests | σ = 3 dB | |

## Open questions

1. **Identifying a node's BSSIDs.** Mesh nodes usually share an SSID, with different BSSIDs per node and band, and the app never groups BSSIDs. Proposal: at a marked node position the strongest BSSIDs per band belong to that node, shown in a short list the user can correct. Needs a real two-node house to confirm.
2. **Band.** v1 plans one band (5 GHz by default, 6 GHz if present). 2.4 GHz coverage is rarely the problem in a house; is that acceptable?
3. **Wired backhaul.** If a node is connected by cable, the backhaul constraint disappears and the best spot is usually further out. v1 option *Wired backhaul*: yes/no per planned node.
4. **Where people are.** All cells weigh the same in v1. Letting the user paint "rooms I use" would change the recommendation a lot at little cost; decide after the first real run.
