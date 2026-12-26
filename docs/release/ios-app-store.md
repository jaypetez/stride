# iOS: App Store Connect answers and review notes

Ready-to-paste answers for App Store Connect (IOS-082). They describe the
local-only iPhone and iPad app and must match
[`docs/legal/ios-privacy.md`](../legal/ios-privacy.md) and the privacy
manifest [`ios/Stride/PrivacyInfo.xcprivacy`](../../ios/Stride/PrivacyInfo.xcprivacy).
When the app's data use changes, update all three in the same PR.

## Before the first submission

- [ ] Fill in the placeholders in `docs/legal/ios-privacy.md`
      (`<developer name>`, `<contact email>`, `<effective date>`) and in this
      file (`<support URL>`, `<review contact name>`, `<review contact email>`,
      `<review contact phone>`).
- [ ] "Delete all data" in You (IOS-050) has shipped. If it has not, remove
      that bullet from the policy's "How to delete everything" section.
- [ ] The Connect Garmin screen (IOS-033) has shipped, so the review notes'
      Garmin path is real.
- [ ] The privacy policy says the profile's heart rates and the PAR-Q flag are
      in backed-up preferences. If they move into the backup-excluded database
      first, update the table and the "Health data" section.
- [ ] The policy URL below opens without signing in.

## URLs

| Field | Value |
|---|---|
| Privacy Policy URL | <https://github.com/jaypetez/stride/blob/main/docs/legal/ios-privacy.md> (also recorded in [`ios-signing.md`](ios-signing.md); the app's coach consent screen links the same URL, `CoachText.privacyPolicyURL`) |
| Support URL | `<support URL>` |

## App Privacy questionnaire

Apple counts data as **collected** only when it leaves the device and is kept
longer than needed to answer the request. Data the app only processes on the
device (the database, the profile) is not collected. Garmin data comes **from**
Garmin to the device under the user's own key; it never reaches the developer.
The one outgoing flow is the optional AI coach, which sends computed numbers to
Anthropic after explicit consent. Declare that flow, matching the privacy
manifest's `NSPrivacyCollectedDataTypes`.

**Do you or your third-party partners collect data from this app?** Yes.

| Data type | Collected | Used for | Linked to the user | Tracking |
|---|---|---|---|---|
| Health & Fitness → **Health** (average and maximum heart rate, heart-rate zone minutes, resting heart rate, HRV, sleep) | Yes, only when the user turns on the AI coach and allows it | App Functionality | No | No |
| Health & Fitness → **Fitness** (distance, duration, pace, elevation gain, training load, fitness, fatigue and form, VDOT, weekly volume, plan paces and sessions) | Yes, same condition | App Functionality | No | No |

Answer **No / not collected** for every other type:

- Contact Info (name, email, phone, address): not collected. The profile name
  stays on the device.
- Location (precise and coarse): not collected. GPS routes are stored on the
  device and never sent.
- Identifiers (user ID, device ID): not collected.
- Usage Data, **Diagnostics** (crash data, performance data), Purchases,
  Financial Info, Contacts, User Content, Browsing and Search History,
  Sensitive Info, Other Data: not collected.

**Tracking:** No. The app does not track users across apps or websites
(`NSPrivacyTracking` is false and there are no tracking domains).

Judgement call for the maintainer: the coach request goes to the user's **own**
Anthropic account with the user's own key, so Anthropic can tie it to that
account. Stride itself has no account and cannot link the data to anyone, and
the request carries no name or identifier, which is why "not linked" is
answered above (as the manifest declares). If App Review disagrees, switch both
rows to "Linked to the user" here **and** in `PrivacyInfo.xcprivacy`.

## Export compliance

`Info.plist` sets `ITSAppUsesNonExemptEncryption` to `false`, so App Store
Connect does not ask on each upload. If it does ask:

- **Does your app use encryption?** Yes, only encryption built into Apple's
  operating system: HTTPS (TLS through `URLSession`) to Garmin and Anthropic,
  the Keychain and iOS Data Protection.
- **Does your app qualify for any of the exemptions?** Yes: it uses only
  standard encryption provided by the operating system and implements no
  encryption of its own. No export compliance documentation is needed.
- The app is not distributed in France with proprietary encryption, so no
  French declaration is needed.

## Beta App Review notes

Paste into TestFlight → Test Information → Beta App Review Information (and
later App Review Information):

```text
Stride is a local-only running coach. There is no Stride account, no sign-in
and no Stride server: all data stays on the device.

HOW TO REVIEW WITHOUT ANY ACCOUNT (demo mode)
1. Launch the app and complete onboarding: enter any name and birth year,
   answer the health screening questions, and accept the health disclaimer.
2. On the last onboarding step, "Where should your runs come from?", tap
   "Try demo". The app loads a synthetic training season, so Runs, a run's
   detail (charts and route map), Plan and You work with no Garmin key.

ABOUT THE GARMIN KEY
Real data comes from Garmin's "Personal API": each user creates their own
API key in their own Garmin Connect account and pastes it into
You > Connect Garmin. The device then downloads that user's own runs and
daily readings directly from Garmin; nothing passes through us. Garmin
issues these keys only to the account owner for their own data, so we
cannot provide a review key; demo mode shows the same screens with
synthetic data.

ABOUT APPLE HEALTH (guideline 5.1.3)
Apple Health is off by default. When the user turns it on in You, the app
asks to READ running workouts, their routes, heart rate, walking and running
distance, resting heart rate and VO2max. It never writes to Apple Health.
What it reads stays on the device in the app's database, which is excluded
from iCloud and device backups; it is never used for advertising or
marketing. In demo mode the switch stays off and explains why.

ABOUT THE OPTIONAL AI COACH (guideline 5.1.2(i))
The coach is off by default and uses the user's own Anthropic API key.
Before the first request a consent screen names Anthropic, lists exactly
which computed numbers will be sent, links both privacy policies, and
offers "Allow" or "Not now". Nothing is sent until the user taps Allow;
the permission can be withdrawn in You or on the coach screen. The coach
never sends names, GPS, raw Garmin data or Strava data (the app does not
connect to Strava).
To see the consent screen: in demo mode open the coach settings in You,
accept the note, paste any text as the key and turn the coach on, then open
a run in Runs and tap "Ask the coach about this run", then "Explain this
activity". The consent screen appears before anything is sent. With a
made-up key, tapping Allow shows "Anthropic rejected your API key", which
is expected.

Stride gives general training guidance, is not a medical device and makes
no medical claims; onboarding includes a PAR-Q health screening and a
disclaimer.

Privacy policy: https://github.com/jaypetez/stride/blob/main/docs/legal/ios-privacy.md
```

| Review contact field | Value |
|---|---|
| First and last name | `<review contact name>` |
| Email | `<review contact email>` |
| Phone | `<review contact phone>` |
| Sign-in required | No (demo mode needs no account) |
