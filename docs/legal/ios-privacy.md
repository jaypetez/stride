# Stride for iPhone and iPad: privacy policy

> **Template, not legal advice.** The maintainer fills in the values in angle
> brackets before this policy is used for TestFlight or the App Store.

- **Version:** 1.3
- **Effective date:** `<effective date>`
- **Who runs Stride:** `<developer name>` ("we")
- **Contact:** `<contact email>`

This policy covers the **Stride app for iPhone and iPad** as it works today: a
local-only app with no Stride account and no Stride server. It does not cover
the Stride web dashboard, the command-line tools or a future group feature. If
Stride ever adds features that send your data somewhere new, this policy will
be updated first and the app will tell you before anything changes.

## The short version

- Your runs, health readings, profile and plans are stored **on your device**.
- Stride has **no servers** of its own. We never receive your data.
- If you connect Garmin, your device downloads **your own** data from Garmin
  with **your own** Garmin key.
- If you turn on Apple Health, the app **reads** your runs and resting heart
  rate from Apple Health on your device. It never writes to Apple Health.
- If you turn on the optional AI coach **and allow it**, the app sends a short
  list of computed training numbers to **Anthropic**, with **your own**
  Anthropic API key. Nothing is sent until you allow it.
- No ads, no analytics, no tracking, no crash reporting, no selling of data.

## What the app stores on your device

| What | Where on the device | In iCloud or device backups? |
|---|---|---|
| Runs and their details (date, distance, time, pace, heart rate, cadence, elevation, laps, sample streams), the simplified GPS route of each run, daily readings from Garmin (resting heart rate, heart-rate variability, sleep, stress, Body Battery, steps, weight), runs and resting heart rate read from Apple Health if you turn it on, training load, fitness and race results, and your training plan | The app's database, in the app's private storage, protected by iOS Data Protection | **No.** The database is excluded from iCloud Backup and from device backups. A new device downloads your runs again from Garmin and reads them again from Apple Health. |
| Your Garmin Personal API key, its expiry date and the short-lived access token Garmin returns, and your Anthropic API key if you add one | The iOS Keychain, "this device only" | Not synced to iCloud Keychain and never restored to a different device. |
| Your profile (name, birth year, sex, units, and the maximum and resting heart rate you enter), whether any health-screening (PAR-Q) answer was "yes", that you accepted the health disclaimer, and settings such as units, sync window, demo mode, the Apple Health switch and the AI coach switches | The app's preferences (iOS `UserDefaults`) | **Yes.** iOS includes app preferences in your device backup (and in iCloud Backup if you use it). |
| Your last illness check-in ("How do you feel?"): which group of symptoms you chose, the day you last chose it and the day it started | A small file next to the database, protected by iOS Data Protection | **No.** It is excluded from iCloud Backup and from device backups, like the database. |
| What you have entered in a first start you have not finished yet: your profile, each health-screening (PAR-Q) answer, the disclaimer, and the source and goal race you chose | A small file next to the database, protected by iOS Data Protection | **No.** It is excluded from iCloud Backup and from device backups. The app deletes it when the first start is finished. |
| The demo season, if you try the demo | A separate demo database | No. It is deleted when you leave demo mode. |

The app may also keep a temporary network cache of Garmin responses, which iOS
does not back up and can clear at any time.

Your profile name is used only to greet you in the app. It is never sent
anywhere.

## Where data goes

### Garmin (only if you connect Garmin)

You create a Garmin Connect **Personal API** key in your own Garmin account and
paste it into the app. The app then talks to Garmin directly
(`personal.connectapi.garmin.com`) to:

- swap the key for an access token, and
- download your activities (including their FIT files) and your daily
  readings (daily summary, sleep, heart-rate variability, stress and weight).

These requests carry your key or token, so Garmin knows they come from your
account. That is between you and Garmin, under Garmin's own terms and privacy
policy. The app only **reads** from Garmin; it never writes or uploads to your
Garmin account. When background refresh is allowed, iOS may wake the app now
and then to download new runs the same way.

You can stop this at any time by removing or revoking the key in your Garmin
account.

### Apple Health (only if you turn it on)

Apple Health is **off by default**. When you turn it on (at the end of the
first start, or in You → Connections → Apple Health), iOS asks you which of these the app may **read**; you can allow any of them, or none:

- **Workouts:** your running workouts (start, end, duration, distance and
  whether it was indoors), so they show up as runs.
- **Workout routes:** the GPS route of each run.
- **Heart rate:** your heart rate during a run.
- **Walking and running distance:** how far you went during a run.
- **Resting heart rate:** used for your readiness on days Garmin has none.
- **VO2max:** asked for with the rest, not yet used by the app.

The app reads these on your device and stores the runs and daily resting heart
rate in its database, like runs from Garmin. A run Garmin also recorded is
stored once (Garmin's copy is kept), and a run you delete in Apple Health is
deleted here at the next read. Nothing read from Apple Health leaves your
device, nothing is stored in iCloud, and none of it is used for advertising or
marketing. The app **never writes** to Apple Health.

You can turn Apple Health off in the same place at any time: the app stops reading, and
the runs it already read stay until you delete them with "Delete all data".
You can also change what the app may read in the Health app (Sharing → Apps →
Stride) or in Settings → Privacy & Security → Health.

### Anthropic (only if you turn on the AI coach and allow it)

The AI coach is **off by default**. To use it you must:

1. read and accept the coach's note about Garmin's terms,
2. paste **your own** Anthropic API key (it is stored in the Keychain), and
3. tap **Allow** on the "Send your training facts to Anthropic?" screen, which
   is shown before the first request and lists everything the coach can send
   and exactly what this request will send. If a later version of the app can
   send something new, it asks you again before it sends anything.

Until you tap Allow, nothing is sent. The app checks your permission again
right before every request.

When you ask the coach to explain something, the app sends Anthropic
(`api.anthropic.com`), over HTTPS and with your key, a fixed instruction text
and the numbers Stride has already computed for that one question:

- **A run:** its date, sport, distance, duration, average pace, average and
  maximum heart rate, elevation gain, training load (and how it was worked
  out), intensity factor, minutes in each heart-rate zone, VDOT, efficiency
  factor and aerobic decoupling.
- **Your fitness trend:** fitness (CTL), fatigue (ATL), form (TSB) and its
  band, the acute:chronic workload ratio, this week's and last week's
  distance, time, load and number of runs, and VDOT.
- **Today in your plan:** the plan week, your training paces, today's session
  and recent plan changes with their reasons.
- **One metric's page:** that metric's value, its change, its range over the
  time shown, and what it means. It can be fitness, fatigue, form, load ratio,
  **resting heart rate, heart-rate variability (HRV), sleep**, VDOT, race
  prediction, training paces, weekly volume, intensity or your running streak.

The app **never** sends your name or any other profile field, GPS positions or
routes, sample streams, laps, FIT files, raw Garmin data, Apple Health samples,
your answers to "How do you feel?",
your Garmin key or your device identifiers. Strava data is never sent: the iPhone and iPad app
does not connect to Strava at all.

Anthropic handles what it receives under
[Anthropic's privacy policy](https://www.anthropic.com/legal/privacy) and the
terms of your own Anthropic account. We never see the request or the answer.
The answer is shown to you and is not stored by the app.

You can withdraw the permission at any time on the coach screen or in the
coach's part of You → Data and privacy. Turning the coach off also deletes your Anthropic key
from the device. Withdrawing stops a request that is in flight and discards
its answer.

### Apple

The run map uses Apple's MapKit. To draw the map, iOS downloads map tiles from
Apple for the area around the run, as any map app does; the route line itself
is drawn on your device. Apple handles this under its own privacy policy.

### Nobody else

Stride has no Stride account, no Stride server, no advertising, no analytics,
no crash or diagnostics reporting and no tracking across apps or websites. We
do not sell or share your data, and we cannot see it.

## Health data

- Health and fitness data is used only to show you your training and build
  your plan. It is never used for advertising or marketing and never sold.
- The app's database, where your runs, Garmin readings and anything read from
  Apple Health live, is not stored in iCloud and is excluded from backups.
- Your last illness check-in stays on this phone. It pauses or eases your plan
  until it is over. It is never sent to Anthropic or anyone else, and never
  shown in a notification, a widget, a calendar file or "Export all data". A
  new check-in replaces it, and one that is over stays until then. You can
  delete it yourself on the check-in screen. After chest pain, dizziness,
  fainting or a racing heart, training stays paused until you confirm that a
  clinician has cleared you, which deletes the answer.
- Data read from Apple Health is never shared with anyone, never used for
  advertising, marketing or data mining, and never written back to Apple
  Health.
- Your answers to the single health-screening (PAR-Q) questions are kept only
  until the first start is finished, so that you can go on after closing the
  app. They never leave the device. After that the app only knows whether any
  answer was "yes".
- The maximum and resting heart rate you type into your profile, and whether a
  PAR-Q answer was "yes", are kept in the app's preferences, which iOS includes
  in device backups (see the table above).
- Stride is not a medical device and does not give medical advice.

## How to delete everything

- **Delete all data in the app** (You → Data and privacy → Delete all data)
  removes the databases, your illness check-in, what an unfinished first start
  has kept, the preferences, every Keychain
  item the app stores, its temporary files, and the workouts Stride scheduled on
  your Apple Watch. If the app is closed before it is done, it deletes the rest
  the next time it opens. If Stride may no longer change the workouts on your
  Apple Watch, it tells you that some may still be there. In demo mode, exit the
  demo first. Events you added to your own calendar stay there, and so do files
  you exported or shared; you can delete them yourself.
- **Delete the app:** iOS removes the app's database, preferences and cache.
  iOS may keep Keychain items after an app is deleted, so also revoke the keys
  below if you want them gone for good.
- **Revoke your keys:** delete the Garmin Personal API key in your Garmin
  account, and delete the Anthropic API key in your Anthropic Console. A
  revoked key stops working everywhere, including any copy left on a device.
- **Data held by others:** your data in Garmin Connect is governed by Garmin.
  Your data in Apple Health stays there and is yours to manage in the Health
  app; deleting Stride's data does not touch it.
  Anything the coach sent to Anthropic is governed by Anthropic's policy and
  your Anthropic account settings. We hold no copy of your data, so there is
  nothing for us to delete.

## Children

Stride is not directed to children under 13 and we do not knowingly collect
anything from them (we collect nothing at all).

## Changes

We will update this page and its effective date before the app's data use
changes, and the app will ask for your permission again before any new kind
of data leaves your device.

## Contact

Questions about this policy: `<contact email>`.
