<picture>
  <source media="(prefers-color-scheme: dark)" srcset="https://gist.githubusercontent.com/anpaiss/78cf5eb76ad50594402b9778008a00a8/raw/BetterETA-card-dark.svg">
  <img alt="Downloads and latest release" src="https://gist.githubusercontent.com/anpaiss/78cf5eb76ad50594402b9778008a00a8/raw/BetterETA-card-light.svg">
</picture>

# BetterETA

> **Version 1.3** — install the APK from the [latest release](../../releases/latest/download/BetterETA.apk). Built and ridden by one rider on one Karoo 3 for three months; read [What to expect on a fresh install](#what-to-expect-on-a-fresh-install) and [What has been tested](#what-has-been-tested) before trusting it on a ride that matters.

> [!IMPORTANT]
> **Location is off until you turn it on.** After installing or updating to 1.3, open BetterETA on the Karoo and turn on **Use my location** at the top of the app page. Your position says where you live and where you ride, so whether BetterETA may use it is your choice, made knowingly. Until you turn it on, the fields show "Location off". See [Privacy and location](#privacy-and-location).

![BetterETA: an arrival time that learns how you ride, gradient by gradient](docs/banner.png)

An arrival time for the Hammerhead Karoo that learns how **you** ride. Instead of dividing the distance left by an average speed, BetterETA looks at every stretch of the route still ahead, asks "how fast do I usually ride a climb like this, on a surface like this?" and adds up the answers. It learns from the rides already stored on your Karoo, keeps learning on every ride, and adapts to the shape you are in today.

## What's new in the next version (not released yet)

- **Fields in groups.** In the Karoo's field list the fields now start with their group and come in that order: *Arrival · ETA*, *Arrival · Time To Go*, *Climb · At The Top*, *Way Home · Minutes Left*. Pages already set up keep their fields.

## What's new in 1.3

**After updating, open BetterETA on the Karoo and turn on "Use my location".** BetterETA now asks before using your position, and it starts switched off, also for those who update. Until you turn it on, the fields show "Location off". What it learned so far is kept.

Why: your position says where you live and where you ride. Whether an extension may use it should be your choice, made knowingly, not something it takes for granted. So it starts off, and you decide.

- **Big warnings you can read while riding**: turn back soon, turn back now, home after dusk and the lost margin on the arrival time now fill the screen with a large title and a few lines, red or amber, instead of the Karoo's thin strip at the top. A tap closes them. The radar bar on the left stays visible.
- **Descents after a slow climb**: a day that starts slow on a climb (snow, mud, a heavy bike) no longer makes BetterETA slow on the descents too. A descent that is really slow still teaches it in a few minutes.
- **Way Home on a loop**: past the half of a loop that ends at home, the rest of the route is your way back, so "Turn back soon" no longer appears a kilometre from home.
- **Popups leave the radar bar visible**: the arrival-time and plan popups no longer cover the radar bar on the left edge.
- **Urgent first**: when a warning comes while a message popup of another extension by the same author is on screen, the message makes way and the warning shows at once.
- **Your location, your choice**: turning "Use my location" off asks first, then deletes what came from your position (speeds learned on each road, surface cache, route copies, logs). The grade and surface tables stay, they hold no places.

Updating keeps the settings and, once the switch is on again, everything BetterETA learned.

## What's new in 1.2

- **Distance to Farthest Point on a loop up a hill**: on a loop that comes back to the start and climbs 100 m or more above it, the field counts down to the top, where you actually turn for home, instead of to the point farthest from the start. Out-and-backs keep the turnaround. Tried on a real ride on 7/12/2026.
- **Miles, feet and mph** when the Karoo's profile is set to imperial: the plan popup, Way Home, To Far Point and the app. A change in the profile shows at once.
- **12-hour clock**: in the Karoo style AM/PM is drawn small next to the time, so the digits keep the size of the other fields ([issue #2](../../issues/2)).
- **Fixes**
  - Way Home in the last minute and a half before dusk no longer says there are hours of daylight left.
  - A dropped and restored connection to the Karoo no longer doubles the work in the background.
  - Changing route while the surfaces are being looked up no longer applies the old route's surfaces to the new one.
  - Way Home's alerts sound again on every new ride, not only on the first one after a restart.
  - A GPS jump (a tunnel, tree cover) can no longer stop the way back from being computed.
  - Stretches outside your offline maps get their surface from OpenStreetMap instead of staying unknown.
  - The learned speeds and the surface cache survive a Karoo switched off while saving.

Updating from 1.1 keeps the learned table, the memory of places and the settings.

## What's new in 1.1

- **The plan, before you start.** Open a route and a popup says how long it should take you, with distance, climbing and the uncertainty; until the ride starts the fields show the same number as "PLAN". See [Data fields](#data-fields).
- **The next climb's top.** Two new fields, **ETA at the Top** and **Time to Top**: when you will be at the top of the climb you are on, or of the next one, and how long it takes, with the same model as the finish.
- **Way Home.** For rides without a plan: how much longer you can keep going out before the way back, retraced along your own track, lands after dusk. A second field, **Way Home: minutes left**, shows the same number alone, and the [BigFields](https://github.com/anpaiss/BigFields) extension can show it in large digits. See [Way home](#way-home).
- **ETA at Next Point.** The arrival time at the next POI you placed on the route: a meeting point, a hut, a fountain.
- **One popup at a time.** BetterETA's popups wait while a popup of another extension by the same author is on screen, and show when it is gone. See [One popup at a time](#one-popup-at-a-time).
- **Fields that fit.** The fields read in the small cells of a ten-field page, and a new look draws them like the Karoo's own fields.
- **Field preview and test popups** in the app, to see every field and popup without a ride.

Updating from 1.0.x keeps the learned table, the memory of places and the settings.

## Why

The Karoo's own ETA takes the distance to the destination and your average speed so far. On a flat ride that works. On a ride that climbs 1000 m in the first half and descends in the second, the first half makes it far too pessimistic and the second half far too optimistic, and it only settles when the ride is almost over.

Over the twelve routed rides logged between September and October 2026, hilly mountain-bike rides of 17 to 40 km, the two estimates were judged the same way: once a minute, how far the predicted time to go was from the time really needed to the finish, as a share of that time. Averaged over the rides:

| | Average error |
|---|---|
| Karoo native ETA | 42 % |
| BetterETA | 10 % |

BetterETA was closer on every one of those rides. On a route ridden before, the error sat between 3 and 7 %. The last of the twelve was ridden on a fresh install, learning from past rides alone: see [What to expect on a fresh install](#what-to-expect-on-a-fresh-install).

## How it works

**The route is cut into short stretches.** When the Karoo starts navigating a route, BetterETA takes the route's line and its elevation profile, smooths the elevation over 50 m to remove the noise, and splits the route into stretches with a gradient each. The time to go is the sum of the times of the stretches still ahead of you.

**A speed for every kind of stretch.** The extension keeps a table of your speeds: seven gradient bands, from steep descents to walls above 16 %, each split by surface, paved, gravel, trail and gnarly. A 6 % climb on tarmac and a 6 % climb on a root-strewn trail get their own speed. You can see the whole table in the app, with the number of seconds of riding behind every value.

**It starts from your past rides.** The Karoo keeps every ride it recorded. On first start, once you have granted the storage permission, BetterETA replays those rides into the table, the last twelve months by default: a year of riding takes about a minute and a half. From then on the table is already yours, and the first ride does not start from guesses.

**It keeps learning, slowly.** During a ride, every second spent moving forward on the route refines the table. The memory is long, about six hours of riding at each gradient, so one slow day with friends does not rewrite how you usually climb. Riding without a route counts too, for the gradient bands.

**It notices the shape you are in today.** Within a ride, a "day factor" compares how you are riding right now with how you usually ride, and scales the whole forecast. Tired legs, a headwind, a loaded bike, company that rides slower: after the first kilometre the forecast follows. A slow climb does not slow the descents still ahead, though: downhill gravity does the work, and a descent learns its own pace within a few minutes of riding it. The factor starts fresh on every ride.

**It remembers places.** Besides the table, BetterETA remembers how fast you actually rode each road or trail segment, in each direction, from the map data. When a route runs over a segment you have ridden before, that memory counts more than the table, and more with every pass. This is where the biggest gains come from: technical trails, villages, broken gravel, where the gradient alone does not tell how fast you go.

**Surface comes from the Karoo's own maps.** The offline maps on the Karoo carry the road surface and the mountain-bike difficulty of every path. BetterETA reads them directly, no network needed. Where no map covers the route it asks the OpenStreetMap servers instead, which needs a connection at the moment the route is loaded.

**Stops are not predicted.** The time to go is riding time. A twenty-minute coffee stop moves the arrival by twenty minutes, as it would in real life, and no estimate can know it in advance. Everything else follows from this: the arrival time shown is "now plus riding time", the pace against plan counts only time spent moving, and the margin against a mandatory arrival time shrinks while you stand still.

**Where you are on the route.** The position along the route comes from the GPS matched to the route line, with checks for the cases where that is ambiguous: out-and-back roads, loops that pass twice by the same spot, a long detour. When the Karoo reports you off route the estimate is paused; when it recalculates the route, the new route is taken and learning resumes on it.

**How sure it is.** Next to the time to go the extension shows a `±`: how far the estimate may be off, narrower on stretches it remembers, wider on stretches it has never seen.

## Data fields

Twelve fields can be added to any ride page from the Karoo profile editor. In its field list they come in groups, the group first in the name:

| Field | Shows |
|---|---|
| **Dashboard** | A whole page: the arrival time, and the time to go with its uncertainty. Once a mandatory arrival time is set, the arrival row also shows it with the margin, and the page takes the colour of the margin |
| **Arrival · ETA** | The arrival time only |
| **Arrival · Time To Go** | The time to go only, with the uncertainty in the label |
| **Arrival · Pace vs Plan** | Riding time against the first estimate of the ride: `+4m` in red means you are arriving four minutes later than planned, `-4m` in green four minutes earlier |
| **Arrival · Margin (MTA)** | The mandatory arrival time and the minutes of slack against it: `+12m` AHEAD in green, `-5m` LATE in red |
| **Route · To Far Point** | Distance left to where you turn for home: the point farthest from the start on an out-and-back, the top on a loop up a hill |
| **Arrival · Next Point** | The arrival time at the next POI you placed on the route when planning it (a meeting point, a hut, a fountain), predicted with the same model as the finish. Once you pass it, the field moves on to the following POI; `no POI` if the route has none ahead |
| **Climb · At The Top** | The time of day you will be at the top of the climb you are on, or of the next one, with the same model as the finish; `no climb` when no top is left ahead |
| **Climb · Time To Top** | How long it takes to get to that top |
| **Way Home** | How much longer you can keep going before the ride back, retraced along your own track, lands after dusk: the minutes left to turn around, with the arrival home if you turned now. Works without a route, see below |
| **Way Home · Minutes Left** | The same minutes alone, in a larger number (on the way back, the minutes to spare). Other extensions can read it, BigFields for one |
| **Switches** | The mandatory arrival time; a tap opens the Switches popup, see below |

<table>
  <tr>
    <td><img width="240" alt="The BetterETA Dashboard page: mandatory arrival time and margin on top of the arrival time, time to go with its uncertainty below, the bottom band free for the Karoo's turn banner" src="docs/dashboard.png" /></td>
    <td><img width="240" alt="The Distance to Farthest Point field above the Karoo's climb graph" src="docs/farthest.png" /></td>
  </tr>
  <tr>
    <td>The dashboard with a mandatory arrival time set, 12 minutes ahead of it</td>
    <td>Distance to Farthest Point above the Karoo's climb graph</td>
  </tr>
</table>

<img width="240" alt="A data page with the new fields: At the Top 10:21, Way Home minutes left 38m, Way Home 38m with home at 10:45 and turn by 10:35, Meeting point 10:19, Time to Top 0:24" src="docs/top-and-way-home.png" />

The new fields of 1.1 on one page: At the Top, Way Home: minutes left, Way Home, ETA at Next Point (captioned with the POI's name, here "Meeting point") and Time to Top.

All the pictures are the Karoo profile editor's preview, where the fields show example numbers; on the road the numbers are yours. Open a route on the Karoo and, a few seconds later, a popup says how long the whole route should take you, with distance, climbing and the uncertainty; DISMISS closes it, or it goes away by itself after 45 seconds.

<img width="240" alt="The plan popup on the Karoo: BetterETA plan, Gravel Montagna Granda, 2:02, 33.5 km, 1235 m D+, ± 29 min, DISMISS" src="docs/plan-popup.png" />

It is the time from your speed table alone, with no day factor because the day has not started. Read it, keep the route or go back and try another: every other route opened before the ride starts brings the popup back, even if the recording was started first and is waiting at the start. The same route opened again within half an hour does not, and the Karoo sending the route again on its own does not either. Until the ride starts the fields show the same number, labelled "PLAN"; once you are moving they switch to the live estimate from where you are, and the popup closes. The dashboard draws its numbers as large as the page allows, in the same condensed font as the BigFields extension. The Karoo draws its turn-by-turn banner over the bottom of the screen, so while a route is loaded the dashboard leaves that band free. Fields redraw only when their text changes and at most every few seconds: on the Karoo's screen every redraw costs battery.

Five looks are available in the app, from the plain Karoo style to coloured tiles; the app shows a preview of each.

## Way home

For the rides without a plan: out along a valley, up a trail you do not know, with the only certainty that the way back is the way you came. The **Way Home** field keeps the track you have ridden and, every 30 seconds, asks the speed model how long it would take to ride it backwards to the start, with the climbs turned into descents and the surfaces as they are. Against the daylight limit the Karoo publishes (civil dusk by default, sunset if you prefer, minus a margin of your choice, 20 minutes by default), it then says how much longer you can keep going out: every minute of outbound riding costs itself plus the extra way back it adds, and that growth is measured on the last ten minutes rather than assumed, so a slow climb that will be a fast descent is not charged twice.

- Outbound the big number is the minutes of further riding the limit allows; the label gives the arrival home if you turned now and the time by which to turn. The **Way Home · Minutes Left** field shows that number alone, larger, for a small cell or for a glance.
- Fifteen minutes before the allowance runs out the Karoo shows "Turn back soon" with a beep, and "Turn back now" when it hits zero. If the ride home as estimated already lands after dusk, "Home after dusk" says so. Each alert fires once and comes back only after five minutes of regained slack. The alerts fill the screen in big letters (amber for soon, red for now), leaving the radar bar on the left visible; a tap closes them.
- Once you ride back over your own track the field switches to BACK with the arrival home and the slack against the limit; a loop that closes on the track, or a return to the start from another direction, shortens the way home accordingly, and leaving the track again extends it from there. On a loop route that ends where you started, once the rest of the route is quicker than riding back the way you came, the way home is the rest of the route: the field switches to BACK and the turn-back alerts stay quiet.
- Without a route the surface of the way home is unknown and the speed comes from the gradient alone; with a route loaded and the rider on it, surfaces and per-way memory are used as for the finish. Without the sun times the big number is simply the time of the way back.

On the 74 recorded rides that end where they started, the way-home time predicted during the ride is within 11 % of the time the return then took, on average (median 8 %), on the stretches actually ridden back along the same track; the file-based replay that produced this number is in the tests (`ReturnReplayTest`). One thing it does not do yet: survive a restart of the extension mid-ride, after which the track starts again from where you are.

## One popup at a time

BetterETA shows popups for the plan and for the mandatory arrival time; PoiAhead shows one for the next fountain. Two popups at the same moment would cover each other. From 1.1 they take turns: a popup that wants the screen while another one is showing waits, and appears as soon as the first one is closed or times out; its beep and its timeout start only then. When two want the screen at the same moment the more urgent goes first (the mandatory arrival time before a fountain, a fountain before the plan). A plan popup still waiting when the ride starts is dropped, and a fountain popup is dropped once the fountain is behind you.

It works between the extensions by the same author that have it: BetterETA 1.1 and PoiAhead 1.2.3 or later. Popups of other extensions and of the Karoo itself do not take part.

## Mandatory arrival time

Some rides have a deadline: the last cable car, dinner, the train home. When a recording starts with a route loaded, a popup asks for a mandatory arrival time, preset to the estimated arrival rounded up to the quarter hour. SET it or DISMISS it; the popup closes by itself after 45 s with no time set. It is asked once per ride.

<table>
  <tr>
    <td><img width="240" alt="Switches popup: the MTA row switched ON, the time still empty and the −15 −5 +5 +15 buttons" src="docs/switches_mta_on.png" /></td>
    <td><img width="240" alt="Switches popup: the MTA set to 21:29 after one tap on +5" src="docs/switches_mta_set.png" /></td>
    <td><img width="240" alt="Switches popup: the MTA row switched OFF, only its label left" src="docs/switches_mta_off.png" /></td>
  </tr>
  <tr>
    <td>MTA on, not set yet</td>
    <td>Set with one tap on +5</td>
    <td>MTA off</td>
  </tr>
</table>

From then on the margin against that time is on the dashboard and in the Arrival · Margin (MTA) field, recomputed every second, stops included. The first time the margin turns negative a full-screen red alert shows the ETA against the time (the radar bar stays visible); it is silenced while the estimate is approximate, off route or rejoining, unless you are more than ten minutes late.

To move the time during the ride, say after a long stop, tap the **Switches** field: the popup has the time with −15 / −5 / +5 / +15 buttons, and an ON / OFF switch. OFF clears the time, silences the alert and skips the popup on the next rides until you switch it back on. The same popup carries the switches of the other extensions by the same author that are installed, such as Auto Loop or the water alerts of PoiAhead, so one field is enough for all of them.

## Install

1. Download [`BetterETA.apk`](../../releases/latest/download/BetterETA.apk) from the latest release.
2. Sideload it onto the Karoo, for example with `adb install -r BetterETA.apk`, or copy it to the device and open it there.
3. Open **BetterETA** from the app list. At the top of the app page, read what BetterETA does with your location and turn on **Use my location**: until then it does nothing with your position (see [Privacy and location](#privacy-and-location)). Updating from an earlier version, turn it on once.
4. Grant the two permissions from the app page:
   - **Allow reading offline maps**, the storage permission. BetterETA needs it to read the Karoo's maps for the surface and the recorded rides for the first learning. Granting it restarts the extension, and the import of your past rides starts by itself about twenty seconds later; the app page shows how many rides it found.
   - **Allow popup**, the "draw over other apps" permission, for the mandatory arrival time popup and the Switches popup. Without it no popup is shown and the fields still work.
5. In the Karoo profile editor, add the fields you want to a ride page: the **Dashboard** alone on a page, or the single fields next to native ones.

![The BetterETA app: field style and the two permissions](docs/app-home.png)

It is not on the Hammerhead app store. New versions install over the old one with the same command; the learned table, the memory and the settings are kept. The import of past rides runs only while the Karoo is not recording: if you install on the trailhead, it waits for the end of the ride.

## What to expect on a fresh install

The first ride is the hardest one for BetterETA, so it was tested exactly that way: on 25 October 2026 the extension was wiped from the Karoo, installed again and taken out with no live learning at all.

- **The import.** Granting the storage permission restarted the extension; twenty seconds later it scanned the 136 recordings on the Karoo, kept the 39 rides of 10 km or more from the last twelve months, 1064 km in all, and built the speed table from them in 75 seconds. The app page showed the count as it went.
- **The first quarter of an hour.** At the start of a 17.6 km ride with 390 m of climbing, BetterETA said 1 h 13 min; the ride took one hour. The table built from past rides was slower than the rider on the day, as it often will be: the recorded rides include the slow ones with family and friends. The day factor noticed within fifteen minutes and the estimate followed; from the fourth kilometre the error stayed within a few minutes.
- **The result.** Over the ride, BetterETA's error averaged 9 %, the Karoo's 19 %. Replaying the same ride through the table that three months of live learning had built gave 8 %: the past rides alone get you most of the way.

So expect a first ride that starts cautious and settles within a quarter of an hour, a handful of rides to bring the table to your own pace, and the biggest gains, the 3 to 7 % above, on routes you ride again, where the memory of places takes over.

## The app page

Besides the field style and the permissions, the app page has:

- **Ride history**: the window of past rides to learn from (3, 6, 12 or 24 months, or all), a button to import rides recorded since the last import, and one to rebuild the whole table from history alone, which forgets everything learned live.
- **Last ride: don't count it**: undoes the learning of the last recording. The table, the segment memory and the comparison history go back to the state before that ride; the recording itself stays on the Karoo. Use it for the day the Karoo was left recording in the car, or for a ride at a pace that is not yours: a ride with a child or a slower friend is lovely, but if it stayed in the table it would nudge the estimate of your solo rides.
- **Learned speed by grade**: the table itself, km/h per gradient band and surface, with the amount of riding behind each value.
- **ETA vs Karoo**: for the last twenty routed rides, how far each estimate was from the truth, judged at the end of the ride as described above.
- **FIELD PREVIEW** and **TEST POPUP**: every field drawn at its real size, down to the half cell of a ten-field page, with sample, longest and no-route values, in dark and light; and the plan and arrival-time popups shown on demand, three seconds after the tap.

![The learned speed table in the app](docs/app-model.png)

## What has been tested

Honestly, this:

- One rider, one Karoo 3, one e-mountain bike, three months of rides in the Italian Alps, 20 to 40 km with 500 to 1500 m of climbing. Nothing is specific to e-bikes except the guesses used for a gradient band before any ride fills it, and after the first import every band is filled from your own rides.
- The Karoo 2 is supported by the SDK but untested. The screen is the same size; the maps are read the same way.
- Routes need an elevation profile, as routes planned in Komoot, Strava or the Hammerhead dashboard have. Navigating to a dropped pin gives no elevations: the gradient is then unknown and the estimate uses your flat speeds.
- When you skip a loop of the route, riding back on a road that the route uses twice, the position can take several minutes to catch up, and the estimate is wrong meanwhile. This has been seen once in three months, it cost seven minutes of wrong ETA, and the fix for it has not been exercised on the road yet.
- The comparison with the Karoo's ETA is honest only when you ride the route to its end. If you load a long route and ride home halfway, the ride's row in the ETA vs Karoo list is meaningless, for both estimates.

Bug reports and rides that went wrong are welcome as [issues](../../issues). Please include the Karoo model, the Karoo OS version and, if you can, the log file: `Android/data/com.anpaiss.bettereta/files/better_eta.log` on the Karoo's storage, readable over USB.

## Privacy and location

BetterETA asks before using your location. Until you turn on **Use my location** at the top of the app page it does nothing with your position: the fields show "Location off", there are no alerts or popups, and the import of past rides waits.

With it on:

- During a ride it uses the Karoo's position and the route you load to estimate your arrival, the way home and the time left before dark, and it learns your pace from the rides already recorded on the Karoo.
- Road surfaces come from the Karoo's offline maps. Only for the areas around your routes that the maps do not cover does it ask the public OpenStreetMap Overpass servers, sending only those areas.
- It keeps on the Karoo only: the track you rode (for the way home), your speeds on each road (to learn your pace), the road surfaces around your routes, copies of the routes you load and a ride log for your own review. There is no account and no server of mine: nothing is sent to the developer. A RideStats backup, if you make one, copies the learned speeds to your own Google Drive.

Turn it off at any time: the app first asks you to confirm, since this cannot be undone; then BetterETA stops using your position at once and deletes the speeds on each road, the surface cache, the "don't count it" copy, the route copies, the logs and the last position. The learned speed table (km/h per gradient and surface, no places in it), the ETA vs Karoo history and the settings are kept.

## For developers

The repository holds two modules: `app`, the BetterETA extension, and `eta-core`, the route, position and speed-model code shared with `boschrange`, an experimental battery-range extension for Bosch e-bikes that is not released.

- Build: `./gradlew :app:assembleDebug`; tests: `./gradlew :eta-core:testDebugUnitTest :app:testDebugUnitTest` (about 200 tests on the model, the ETA engine, the position on the route and a replay of recorded rides). The `karoo-ext` SDK and the shared [KarooSwitches](https://github.com/anpaiss/KarooSwitches) library come from GitHub Packages, which needs `gpr.user` / `gpr.key` in `~/.gradle/gradle.properties` (a token with `read:packages`).
- CI: every push runs the tests and builds a debug APK. A tag `vX.Y` builds the release APK, signed with the repository secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`, and attaches it to a GitHub release as `BetterETA.apk` together with the Karoo extension manifest. `GPR_TOKEN` is the token the workflow uses for GitHub Packages.
- Diagnostics on the device: `better_eta.log` (human-readable, three rotated generations) and `better_eta_samples.csv` (one row per second while recording, with every quantity next to the Karoo's own) in `Android/data/com.anpaiss.bettereta/files/`. The `tools/` folder has the Python scripts that replay those files through the model, which is how every change to the model is judged before it ships.
- boschRange's comparison with Bosch Flow: Flow's predicted arrival % (`flow_pred_start_pct`, `flow_pred_mid_pct` in the ride history JSON, filled in by hand from the Flow screenshots) is always Flow's prediction in SPORT mode.

<!-- battery:bettereta -->
## Battery use

**0.2 % of the Karoo's battery use**, measured with Android's battery statistics (provisional, Karoo 3, 4 November 2026). How it was measured, and why the number is provisional: [the battery measurements of the extensions](https://lagorai.bike/blog/karoo-extensions-battery-use/).
<!-- /battery:bettereta -->

## Is it safe?

- The code is all here, open source.
- `BetterETA.apk` 1.2 on [VirusTotal](https://www.virustotal.com/gui/file/0927ddea20e229e99e20c642036493b39bfc55a07ef207e0326523bbdeb8cb3b): none of the 66 antivirus engines flag it.
- Its SHA-256 is `287c129a4890b23dc9392c952ca409e00cc27db1d1781d4789bcda263dc6b615`; compare it with the file you downloaded (`certutil -hashfile BetterETA.apk SHA256` on Windows, `sha256sum BetterETA.apk` elsewhere).
- The APK is built by GitHub Actions from the tagged source, with a signed provenance, and the release notes link its VirusTotal report. Check the provenance with `gh attestation verify BetterETA.apk -R anpaiss/BetterETA`.

## Support

BetterETA is free and open source, and will stay that way. If it made a ride better, you can [buy me a coffee on Ko-fi](https://ko-fi.com/anpaiss): it pays for the small things, a development board, a 3D-printed case, a few hours of testing on the trails.

## License

MIT, see [LICENSE](LICENSE). The bundled Barlow Condensed font is licensed under the SIL Open Font License 1.1 ([`app/src/main/assets/OFL-BarlowCondensed.txt`](app/src/main/assets/OFL-BarlowCondensed.txt)).

Built with [karoo-ext](https://github.com/hammerheadnav/karoo-ext) by Hammerhead, licensed under the Apache License 2.0.

BetterETA is an independent project, not affiliated with or endorsed by SRAM or Hammerhead. Hammerhead and Karoo are trademarks of SRAM, LLC.

If you build on this code, or on its ideas, a mention is much appreciated: a link to this repository is enough.
