# Home mode — user guide

Home mode helps you place the nodes of a mesh Wi-Fi in a house. You mark the router, measure where the
app asks, and it recommends **where the next node should go**. Then you place it, measure the same spots
again, and the app shows **where the signal improved and where it got worse**. Spanish version:
[home-mode-guide.es.md](home-mode-guide.es.md). How it works inside: [home-mode.md](home-mode.md).

You need a floor-plan image of the house seen from above, Android 11 or newer, and the Wi-Fi scan
permission. A phone that reports **6 GHz** lets the app plan 5 and 6 GHz together; without it, 6 GHz is left
out and the app says so.

## The first time on a floor

1. **Scale.** The app offers to set it (you can choose *Later*). Tap two points of a distance you know:
   **the longer, the better** (a whole wall, the width of the flat). A door is too short: a small error
   becomes a big one across the house, and the app warns you with the error it could cause. Then it tells you
   how big the plan is with that scale (*"the plan measures 11.2 × 33.6 m"*): if that does not match your
   home, choose *Correct it*. Without a scale everything still works, but distances are approximate and the
   screen says so.
2. **How to measure.** Choose **Home** (guided), **Analysis · points** or **Analysis · continuous route**.
   You can change it any time from the chip at the bottom left.
3. **Start.** One confirmation tells you what comes next. It has *Do not ask again*; the same setting is in
   the survey guide settings (*Ask before starting*).

## The footer

One sentence tells you what to do now. Under it, three controls: the **mode chip** (tap it to change mode),
the **main button** of the step, and **Undo**. *Scale*, *Note*, *Measurements…* and (in Home) *House
limits…* are in the ⋮ menu at the top.

## Measuring in Home mode

1. **The router.** Tap it on the plan (or a node that is already on this floor). Tap elsewhere to move it
   until it is scanned. Stand next to it and press **Scan here**. The app learns your network from that scan
   (it asks which one if it cannot tell, with the likeliest first) and which radios are the router's, per band.
2. **Readings.** The app shows **one highlighted ring at a time** ("Reading 3 of 10"). Walk to it and press
   **Measure here**. A tap on the plan never measures in Home mode, so you cannot take a false reading by
   accident. If the spot is blocked (a shelf), **long-press the ring and drag it**, or press **Can't measure
   here** and it is dropped for good and the rest is replanned. **Undo** removes the last reading.
3. **Result.** When there are enough readings, press **See result**. A green zone on the plan shows where
   the next node can go, with a star on the best spot. The dialog gives, per band, the share of the house
   covered now and with the node, and **how sure the app is** (good / medium / low). The grey area is what it
   took to be your house; if that is wrong, see *House limits* below. If the house is already covered it
   says no extra node is needed.
4. **Placing the node.** Put it in the zone and press **I placed it**. The app starts a **new dated
   measurement** (named *With the new node*) and brings back all your points as pending, at exactly the same
   places. The new node starts at the recommended spot: tap the plan to correct it, stand next to it and press
   **Scan here**.
5. **Check.** Measure the same spots again, one by one. When none is left, press **See comparison**.

## The comparison

It is drawn on the plan: **green where the signal improved, red where it got worse**, faded away from the
measured points (the app never invents what it did not measure). Each point shows its change written on it:
`+9`, `−7`, `·` (same), `✕` (no longer heard), so you never depend on colour alone. Tap a point to read its
dBm before and after. The chip chooses the band; **Details** gives the full text: coverage before and after,
better / same / worse, whether the average change is more than noise, the worst points and which node now
serves each point. Changes under 5 dB count as *same*: two scans of one spot differ by that much on their own.

It compares **signal only**. Speeds towards the Internet depend on your provider, the server and the hour as
much as on the Wi-Fi, so they are not compared. A new node can also make a point **worse** (the phone
prefers it over a stronger node further away): the app shows those, it does not hide them. For a fair
comparison use the same phone, the same networks and bands, and a similar time of day.

## House limits (optional)

You do not need them: without them the app takes your house to be what you have measured. Menu → **House
limits…** lets you draw the **outline** (tap the corners, then *Done*), mark a **part that is not the house**
(a light well, a staircase) or clear them. Draw them if the grey area on the result is wrong. They belong to
the floor, not to a measurement, so you draw them once.

## Dated measurements

Menu → **Measurements…** keeps the history of one plan. *New measurement* (date, optional name and a note of
what changed) can copy the points of the active one as pending, so you measure the **same spots**. Tap one to
make it the active one, compare it with the active one, rename or delete it. **Evolution** shows a **line chart** (solid line: points; dashed: routes; one line per band, a gap where it was not heard or not done) with the same figures in text below, each measurement with its name and note. Switching never loses a measurement, even if the app is closed in the middle.

## One plan, three ways to measure

On the same plan you can use **Home**, **Analysis · points** and **Analysis · continuous route**, in any order and mixed. Everything goes into the same measurement and the same export: the points and the routes together in the ESX and the results JSON, and home mode's own file (`wiprober-home.json`: the nodes with their radios, the network, the limits, which points are home points and what the app recommended) beside them. A scan next to a node measures the AP itself, so analysis tools leave it out of the coverage of the house.

## Exporting

*Export* works as always. If the floor has several measurements, the zip has **one folder per measurement**,
`<project>-YYYYMMDDHHMM/`, each with its `.esx`, `wiprober-performance.json` and report: an Ekahau project
cannot hold the same floor twice, so each date is its own file. With several floors, there is a folder for
each moment at which any floor got a new measurement, and every floor shows the measurement that was in
force then. [wifianalisys](https://github.com/mpedreira/wifianalisys) reads the zip: its normal analysis uses
the latest measurement and `--evolucion` shows how the coverage evolved. Format:
[wiprober-performance.md](wiprober-performance.md).

## Good to know

- It is an **estimate**, not a simulation of the house: it learns from your readings. The first
  recommendation is the least precise; with two nodes in place it improves.
- It plans **one node at a time** and **one floor at a time**. On another floor, mark a node that is already
  on that floor.
- The recommendation keeps a good link to the node already in place (a wireless node on a weak link makes
  everything worse).
- Everything stays on the phone; nothing is sent anywhere. See the [privacy policy](privacy-policy.md).

## If something does not work

| You see | What to do |
|---|---|
| *I can't hear that network here* | Get closer to the node and scan again. |
| The result says confidence **low** | Take more readings, especially far from the router and on both sides of walls; check the scale. |
| Percentages look too low | The grey area may include parts that are not your house: draw the house limits. |
| 6 GHz is not in the result | The phone did not hear a 6 GHz network (or cannot scan it). Nothing was invented. |
| A ring is somewhere you cannot go | Long-press and drag it, or *Can't measure here*. |
