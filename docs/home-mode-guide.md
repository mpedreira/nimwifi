# Measuring with nimWifi — user guide

nimWifi measures the Wi-Fi of a floor plan in three ways (**Home**, **Stop-and-Go** and **Continuous**), lets you
**place the access points** on the plan, keeps **dated measurements** of the same plan and **compares** any two.
**Home** is the guided one: it recommends where the next AP of a mesh should go. Spanish version:
[home-mode-guide.es.md](home-mode-guide.es.md). How Home works inside: [home-mode.md](home-mode.md).

You need a floor-plan image seen from above, Android 11 or newer, and the Wi-Fi scan permission. A phone that
reports **6 GHz** lets the app plan 5 and 6 GHz together; without it, 6 GHz is left out and the app says so.

## The idea: a plan, layers, modes

- A **project** has one or more **floors** (plans).
- A floor has **dated measurements**, which the app calls **layers**. Each layer is one visit: a date, an optional name and a note.
- In a layer you can use **any mix of modes**. Measuring in Stop-and-Go and then in Continuous goes into the same layer.
- The **APs you place** belong to the floor, not to a layer: they are the same in all of them.

Under the floor selector there is the list of **layers** of the floor (pick one to put it on the plan), **New layer** and **Delete** (any layer, the one on the plan too; the last one of a floor cannot be deleted). The left button of the footer is **Finish** while a layer is being measured: it
closes and saves the layer and takes you back to the projects. *New layer* starts a new dated measurement of the
same floor (the points of the previous one come back as pending, at the same places, so you measure the same
spots) and asks how you want to measure it.

## The first time on a floor

1. **Scale.** The app offers to set it (you can choose *Later*; Back counts as *Later*). Tap two points of a
   distance you know: **the longer, the better** (a whole wall). A door is too short: a small error becomes a big
   one across the house, and the app warns you. Then it tells you how big the plan is with that scale: if that does not
   match your home, choose *Correct it*.
2. **How to measure.** A full-screen picker with big buttons. **Without the scale the guided parts are disabled**
   (Home, Place the APs, House limits) and the screen says why; Stop-and-Go and Continuous always work.
3. **Start.** One confirmation tells you what comes next. It has *Do not ask again*; the same option is in the
   settings.

## The picker

- **Home (guided)**: see below.
- **Stop-and-Go**: you tap the plan where you stand and press *Measure here*. A tick chooses whether each
  point also runs the throughput tests.
- **Continuous**: you walk and it measures all the way; tap the plan at each turn.
- **Place the APs**, **House limits** and **Measurement settings**.

You can open the picker again at any time from the ⋮ menu (**Add a kind of measurement…**).
*Finish* is the same in every mode.

## Place the APs

Put on the plan every access point of the site: 1 to 3 in a house, dozens in a big building. **Tap the plan** to add one,
**long-press an AP** to edit it: rename, mark it as **the router**, **move** it (then tap its new place), set its
**radios**, or delete it. Press **Undo** to take back the last edit (up to 100). Press **Done** when finished. The first AP is taken for the router.

Radios (a physical AP broadcasts several: 2.4, 5, 6 GHz and one per network) are what lets the analysis say *which AP*
a reading came from. You do not need to do anything: **after the first reading the app proposes them** (the radios
heard strongest nearest to each AP; the radios of one AP share their address but the last byte, so they go together).
Edit them any time with a long press: tick them from what was heard near the AP, or type them (the only way before
the first reading). Radios you set yourself are never changed by the proposal. The other networks of the same AP (a guest or IoT network: same MAC but for the last byte) are taken as that AP's too, so they are not shown as foreign.

### Versions of the layout (when the APs change)

The layout of the APs has a **history**, with a date for each change. When you open *Place the APs* with APs already placed, it asks what you are changing:

- **Correct what is documented**: an AP was recorded wrongly. The layout in force is fixed in place; no physical change is recorded and no date is invented.
- **The APs changed physically (new version)**: you moved an AP, added or removed one. Edit freely (many moves are one change); when you press *Done* it lists what changed and asks the **date and time it took effect** (it can be in the past, to document a change after the fact; not in the future) and an optional note, and you confirm. The earlier layout is kept.
- **See the versions…**: look at any version on the plan, or correct one that was documented wrongly. The menu has *Versions of the APs…* too.

Moving or renaming an AP keeps it the same AP; a deleted AP's number is never given to another. The plan draws the layout that was in force for the layer you are looking at. A project from before versions has one layout whose past is unknown (the app says so and does not invent dates). A comparison says which APs moved, were added or removed between the two dates, and warns if a measurement was taken across a change.

The APs are drawn on the plan in every mode and exported (`wiprober-aps.json`).
**Foreign APs**: menu → *Show foreign APs (rogue)* shows, at every measured point, the strongest radio that belongs to none of your APs *as they were when the reading was taken* (neighbours, an AP of yours you have not placed, an intruder), and *Foreign APs: list…* lists them with network, channel, best signal and where they are heard. It needs the radios of your APs. In the configuration (*Foreign APs (rogue)*) you set the weakest signal that counts (−85 dBm by default) and whether radios with the name of **your own network** are told apart: those are flagged (red ring, first in the list), because they are usually an AP of yours that was never placed.

**APs of other floors**: in a project with several floors, menu → *APs of other floors…* says, for each floor, which of the APs you placed on the *other* floors it hears, with the best signal and in how many points. It uses only the readings (the radios of your APs tell which floor each AP is on): it is not a model of the building and it does not estimate how much a floor slab attenuates. It needs the APs of the floors to have their radios.

## Home mode

Home measures where the app asks and recommends **where the next AP should go**. It does not place anything itself:
the APs are placed with *Place the APs*.

1. **The router.** Home works from the APs you placed in *Place the APs* (one inventory: it keeps no list of its own). It starts from the router you placed; **if the router already has its radios and the network is known, there is nothing to mark or scan**. If there is none, it sends you to *Place the APs* and
   brings you back when you press *Done*. Stand next to the router and press **Scan here**: the app learns your
   network from that scan (it asks which one if it cannot tell) and which radios are the router's.
2. **Readings.** One highlighted ring at a time ("Reading 3 of 10"). Walk to it and press **Measure here**. A tap on
   the plan never measures in Home, so you cannot take a false reading by accident. If the spot is blocked,
   **long-press the ring and drag it**, or press **Can't measure here**: the spot is dropped for good, and so is what
   lies further out in the same direction (it usually means outside the house), and the rest is replanned.
3. **Result.** When there are enough readings (8 spots, in at least 2 distances and 3 directions, when you have not
   drawn the house limits), press **See result**. A green zone shows where the next AP can go, with a star on the
   best spot; **long-press the plan to move the star** if you prefer another place. The dialog gives, per band, the
   share of the house covered now and with the new AP, and **how sure the app is** (good / medium / low).
4. **Place the recommended AP.** The button takes you to *Place the APs* with the new AP already at the star: move
   it if it is not where you put it, and press **Done**. That starts a **new dated measurement**.
5. **Same spots again.** The next measurement asks for **the same spots as the previous one** (with the moves you made),
   one by one. When none is left, Home goes on from the readings.
6. **Compare.** From the main menu, see below.

## Reconfigure my access points (experimental)

Choosing **Home** opens three ways on: **Place a new access point** (the flow above), **Reconfigure my access points** and **Validate my Wi-Fi** (the comparison below). *Reconfigure* answers: *are my APs well placed, which one should I move, where, and what can I expect?* It never recommends buying anything and moves **one AP at a time**.

- **What it needs**: the plan's scale, the network (Settings → Coverage network), your APs placed with their radios (they are proposed after the first reading) and readings spread over the house: the app asks for more where it needs them. Drawing the house limits helps it know how far the house reaches. An AP whose radios were heard in fewer than 5 readings is never moved: the app cannot know what it contributes.
- **The diagnosis** (the *Diagnosis* button of the result): per band, the share of measured points covered, weak and without signal, the median and 10th percentile of the best signal, and for each AP in how many points it is the strongest, how much of the house is covered only thanks to it, how much overlaps with another, and its estimated link. The strongest AP by signal is **not** the AP a device is connected to, and an AP that dominates few points is **not** called redundant: it may cover a zone nobody else does or relay the mesh (it is only said to be possibly underused).
- **On the plan**, a letter and a colour at each measured point tell which AP is the strongest there **by signal** (with its legend in the result); it is not the AP a device is connected to. In Mixed connection mode it asks once how the AP it would move connects (wired or wireless). The earlier reconfigurations are kept in a history.
- **The answer**: either **move AP X** (from where to where, a zone and a best spot drawn on the plan, a dashed arrow, the cells that would get better in green and worse in red, dashed to show they are **estimated**), with the profile used, the estimated coverage before and after per band, the possible regressions, the link (estimated, see the connection mode), and a confidence that is never high; or **keep the current distribution** when no move gains enough. A position that makes any band lose more than 10 points of coverage, or leaves a wireless AP without a reasonable link, is ruled out. Fixed APs (the router by default) and positions you dropped are respected.
- **I've moved the access point**: opens *Place the APs* with that AP already at the recommended place (the same AP, never a new one): move it to where you really put it, press *Done*, and confirm the **new version of the layout** with its date. The previous layout is kept. A new measurement starts asking for the **same spots** as before, with the same ids and places.
- **Judging it**: when they are all measured, *See the result of the move* compares the two measurements **on the physical points they share** (a share of points, never mixed with the estimated share of the house), sets the forecast against what was measured at those points, and concludes: **keep the new configuration**, **revert to the previous configuration** (a new version equal to the old one: the history of the move stays) or **more measurements required**. A gain in the band that matters never hides a serious loss in another. You can then repeat the process with another AP.

**This is experimental.** The model cannot take one AP cleanly out of the signal of all of them, and it knows nothing about the walls at the new place, so the estimate is deliberately conservative; it is a hypothesis to check by measuring, not a radio simulation, and the result is only "validated" when you have measured again.

In **Mixed** connection mode, *Place a new access point* asks once how the new AP will connect: wired (no wireless link is required; the place needs Ethernet) or wireless (the link is estimated). Until you say, it is planned as wireless, the stricter case. A band the phone **cannot scan** (6 GHz) is listed as unsupported and left out, which is not the same as a band that was not detected.

## Compare measurements

Menu → **Compare measurements…** (also in the menu of each project on the projects screen; needs two or more measurements of the plan, **from any mode**): choose the earlier
and the later one. It is drawn on the plan: **green where the signal improved, red where it got worse**, faded away from
the measured points (the app never invents what it did not measure). Each point shows its change written on it: `+9`, `−7`,
`·` (same), `✕` (no longer heard). Tap a point to read its dBm; the chip chooses the band; **Details** gives the text.
Changes under 5 dB count as *same*: two scans of one spot differ by that much on their own.

- **Same spots** (copies of the previous measurement) compare best.
- Points that are **not the same spot** (free Stop-and-Go points, a route) are paired with the closest reading of the
  other measurement within **2 m**, one to one. The result says how many pairs were made that way: it is
  **less reliable** than measuring the same spots again. A continuous route takes part, each of its scans placed where
  the walk was at that time.

It compares **signal only**: Internet speed depends on your provider and the hour as much as on the Wi-Fi. A new
AP can also make a point **worse** (the phone prefers it over a stronger one further away); the app shows those. For
a fair comparison use the same phone, networks and bands, and a similar time of day.

## Photo

Menu → **Photo (with note)**: the camera opens first, then a note with text, at the place you tap on the plan. Pictures are
reduced (1280 px, medium JPEG quality): they document the place, they are not for printing.

## House limits (optional)

You do not need them: without them the app takes your house to be what you have measured. They are in the picker (**House limits**)
and, in Home, in the ⋮ menu. Draw the **outline** (tap the corners, then *Done*), mark a **part that is not the house** (a light well,
a staircase), or clear them. Draw them if the grey area on the result is wrong. They belong to the floor, so you draw them once.

## Wi-Fi optimization (settings)

In the configuration, the section **Wi-Fi optimization** says what the recommendations prioritise and how your APs connect:

- **Profile**: *Smart Home / IoT* (2.4 GHz 80 %, 5 GHz 15 %, 6 GHz 5 %: sensors, cameras, home automation), *Balanced* (30 / 40 / 30, the default) and *High Performance* (10 / 40 / 50). The bar shows the weights. They are how much each band's **coverage** weighs when choosing where to put an AP: they are not a promise of speed or stability, they do not change the signal thresholds (PDA, voice, data) and they apply to the readings you already have, so changing the profile recomputes without measuring again. A band that could not be used (not heard, or not enough readings) is left out and its share goes to the others; if the band the profile cares about most is the one missing, the result says it is less sure.
- **Connection between APs**: *Wireless mesh* (the default, as before), *Wired Ethernet* (no wireless link is required; the proposed places need Ethernet), *Mixed* (each AP says if it is wired or wireless in its menu; the new AP is planned as wireless, the stricter case) and *Unknown* (the link cannot be confirmed: a safer margin is asked for). The link of a new AP is always an **estimate** from the readings, never a measurement of the real link.
- **Backhaul** (not in Wired): the band (*automatic* = 5 and 6 GHz; 2.4 GHz only when you choose it) and the minimum signal (−62 dBm to start). A band without readings is never replaced by another: the result says there is no recommendation until you measure on it or change it.

The result dialog tells which profile it used and the weight of each band; the app **saves the recommendation as it was shown**, with these parameters, and the export carries it (it is not recalculated with later settings).

## Settings and project defaults

The **Settings** button of the picker (or ⋮ menu → *Configuration*) opens the full configuration screen, the same one reached from the projects screen. Its *Measurement* section holds: *Ask before starting*, the coverage shade and the **suggested
next point of Stop-and-Go** (**off by default**; turn it on if you want it), spacing, the signal profile and its thresholds, the network,
**GPS position** and **colouring points by verdict**.

Its *Performance tests* section turns **iPerf3** and the **Internet speed tests** on or off (off by default).

On the projects screen, **Settings (defaults of every project)** opens the same screen and edits the same options as **defaults**. A project reads the defaults for every
option it has not changed; changing one inside a project affects only that project, and the rest keep following the defaults.

## Dated measurements

Menu → **Measurements…** lists the layers of the plan: make one the active one, compare it with the active one, rename or delete it.
**Evolution** shows a line chart (solid: points; dashed: routes; one line per band, a gap where it was not heard or not done) with the
same figures in text below. Switching never loses a measurement, even if the app is closed in the middle.

## Exporting

*Export* works as always. If the floor has several measurements, the zip has **one folder per measurement**, `<project>-YYYYMMDDHHMM/`, each
with its `.esx`, `wiprober-performance.json` and report, and, when they exist, `wiprober-home.json` (Home: network, nodes, limits,
which points are Home's and the recommendation) and `wiprober-aps.json` (the APs you placed). With several floors there is a folder for each
moment at which any floor got a new measurement. [wifianalisys](https://github.com/mpedreira/wifianalisys) reads the zip: names the APs,
draws them, lists the foreign ones and compares. Format: [nimwifi-performance.md](nimwifi-performance.md).

## Get the results online

You do not need to install anything to read the results: open **[wifi.apazon.org](https://wifi.apazon.org)**, choose the ZIP you exported and get the report (coverage per band, roaming, channels, foreign APs, the APs you placed, what Home recommended, the reconfiguration and its verdict, and how the coverage evolved between measurements; comparisons say which APs changed). The analysis runs **in your browser**: the file is never uploaded (there is no server to receive it). The first visit downloads the analysis engine from the same site (about 7 MB over the network, then cached); you can save the report from the page.

## Good to know

- Home is an **estimate**, not a simulation of the house: it learns from your readings. The first recommendation is the least precise.
- It plans **one AP at a time** and **one floor at a time**.
- Everything stays on the phone; nothing is sent anywhere. See the [privacy policy](privacy-policy.md).

## If something does not work

| You see | What to do |
|---|---|
| Home is disabled in the picker | Set the plan's scale first (⋮ menu → Scale). |
| *I can't hear that network here* | Get closer to the router and scan again. |
| Home keeps asking for readings | Spots outside the house: press *Can't measure here* (the app also drops what lies further out that way), or draw the house limits. |
| The result says confidence **low** | Take more readings, especially far from the router and on both sides of walls; check the scale. |
| Percentages look too low | The grey area may include parts that are not your house: draw the house limits. |
| Foreign APs says it needs radios | Measure once (the radios are proposed) or set them with a long press on each AP. |
| 6 GHz is not in the result | The phone did not hear a 6 GHz network (or cannot scan it). Nothing was invented. |
| Back does not leave | Back first cancels what is half done (a calibration, a note, a route about to start, a comparison); press it again. |
