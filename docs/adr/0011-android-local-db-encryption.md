# 0011. Android local database: unencrypted at rest, kept on the device

- Status: Accepted
- Date: 2026-11-05

## Context

The Android app ([ADR 0010](0010-solo-garmin-mvp.md)) keeps its Room database
(`stride.db`, and `stride-demo.db` in demo mode) in the app's private storage.
It holds synced runs (summaries, laps, HR/pace streams), daily wellness,
computed metrics, and the PAR-Q "health check" flag. The athlete profile
(name, birth year, HR anchors) sits in a Preferences DataStore next to it.

Secrets are already handled separately: the Garmin key, its cached token and
the optional Anthropic key are encrypted with a Tink AEAD whose master key
lives in the Android Keystore (MVP-004). They are excluded from cloud backup
and from device-to-device transfer.

The audit (AUD-041) found two gaps around the rest of the data:

- The database is stored unencrypted, and `data_extraction_rules.xml` let it
  travel in a device-to-device transfer.
- `AndroidManifest.xml` set `android:allowBackup="true"`, although every
  cloud-backup domain was excluded, so the flag said the opposite of what the
  app does.

Options considered:

1. **SQLCipher for Room.** Encrypts the database file with a key wrapped by the
   Keystore. It adds about 7 MB of native libraries per ABI to a sideloaded
   APK, makes every query slower (page-level AES), needs a one-off migration of
   existing plaintext databases, and makes Room schema testing (Robolectric,
   `MigrationTestHelper`) harder. It also ties the database to the Keystore, so
   a lost key loses the data.
2. **Accept the risk and keep the data on the device.** Rely on Android's
   app sandbox and file-based encryption, and stop the data from leaving the
   device through backup or transfer.

## Decision

Accept the risk of an unencrypted database (option 2), and make sure it never
leaves the device by Android's backup paths:

- `android:allowBackup="false"` in the manifest.
- Cloud backup excludes every domain (unchanged), and **device-to-device
  transfer now excludes the `database` domain** in addition to the secrets.
  A new phone starts without runs and re-syncs them from Garmin.
- `ManifestSecurityTest` asserts both, on the source resources and on the
  merged release manifest, so a regression fails `./android/gradlew -p android check`.

Rationale:

- Since Android 10, app-private storage is protected by file-based encryption
  tied to the user's lock screen, and the sandbox stops other apps from reading
  it. SQLCipher would mainly add protection on rooted or compromised devices,
  where a running app's Keystore key is reachable anyway.
- The data is training data the user already holds in Garmin Connect, and
  Garmin remains the source of truth: losing the local copy costs a re-sync,
  not data.
- The cost of SQLCipher (APK size, query speed, migration, harder tests) is
  high for a small, offline-first, sideloaded app (ADR 0010).

## Consequences

- Anyone with root access, or a forensic image of an unlocked device, can read
  runs, wellness and the PAR-Q flag. This is the accepted residual risk and is
  recorded on the MASVS L1 checklist (SEC-003) as MASVS-STORAGE-1 "accepted".
- A device-to-device transfer carries non-secret preferences (onboarding done,
  profile, units) and the training plan, but no database and no secrets, so the
  user reconnects Garmin and runs re-sync. If they were in demo mode, the demo database is recreated
  empty until they leave and re-enter demo mode.
- Revisit this ADR if the app starts storing data that Garmin does not hold
  (for example free-text notes or medical history), if it ships on the Play
  Store to a wider audience, or if Room gains first-party encryption support.
  Moving to SQLCipher later means a new ADR that supersedes this one and a
  plaintext-to-encrypted migration.

## Health check-in note (#1134, #1135)

Since the Android revamp the phone also keeps the runner's last illness
check-in: a symptom group and two dates, which Garmin does not hold. The user
decided to save it on the phone only. It is in its own app-private DataStore
file (`stride_checkin`), unencrypted like the wellness data here, and left out
of backups and device transfer. It is one answer, not a medical history, so the
decision above stands; keeping more than the last one would reopen it.

Beside it the file keeps the first and last day of the illnesses before that
answer, for up to eight weeks and without what they were: the recovery block
after a race has to count them. They go with the answer when the runner deletes
it, and with a wipe, and they are never exported. An answer that cannot be read
stays, because it may have been a stop, but the dates before it can be deleted.

The same file also keeps the last pain check-in: where it hurts, how much, since
when, whether it changes how the runner runs, and the day of the answer. The
runner's own note is never kept, only whether it asked for a stop. The next
answer replaces it, and the runner can delete it.

With the pain answer the phone keeps the days on which earlier answers said it
hurt: dates only, never where or how much. "No pain" works like "I feel fine"
after an illness, unless its note names a warning sign: the answer goes, what
the plan says of it becomes neutral, and the first and last day of each period
that hurt stay, without the area, the severity, the side or the note. The dates
are kept because the recovery block after a race counts the days that
hurt: without them the block would jump ahead as soon as the runner feels
better. They pause or ease no other day. This is more than the last answer. The
reasons above still hold for it: the dates are in the same file, so they stay
out of backups and device transfer, and the JSON export leaves them out.
Deleting the answers, also when only dates are left, and "Delete all data"
remove them. Keeping where or how much it hurt, or dates for longer, would
reopen the decision.

The limit of eight weeks (56 days) holds for the dates of both without a new
answer: the app drops what is older when it is opened, after each sync and with
each answer. An app that is never opened and never syncs drops nothing.

The answer itself never leaves the phone, but a plan the runner eased after a
pain check-in shows its effect. The plan file is not in backups, and a
phone-to-phone transfer does move it: with its eased days, the holds and their
cause, and the reason ("Knee pain check-in"). Deleting the answer makes the
reason and the session texts in the stored plan neutral; the eased days and the
holds stay, because the engine needs them to keep easing. The holds are marked,
so no screen and no later re-plan names their cause again. The JSON export holds
the plan with its eased days and the dates of the holds. It says "Check-in" for
the reason and leaves out the cause, whether or not the answer was deleted.

The JSON export also holds the coach chat, without what could name an illness
or pain: questions the app answered itself (safety messages and referrals to a
doctor, physiotherapist or dietitian) and everything asked while a check-in
held training back stay out, with their answers. Which questions those are is
decided by words, in English only, so one the screen does not recognise is
exported like any other.

## CLI and API note (#1279)

The CLI and the API keep the same one answer when a note tells of an illness:
the symptom group and the two dates, never the note. After "I feel fine" or a
clearance only the last day it held stays, until no longer long run waits for
it. It is a file of its own in the data folder (`check-in.json`), readable by
the owner only, like the tokens. No response, calendar, workout file, MCP
output, log line or prompt to Claude says what was reported; they show only
what is left of training. Only a deliberate report is kept (the CLI's `--note`,
a POST), never the note of a GET. The runner can delete it, except for a stop,
which their word that a clinician has cleared them ends. `stride disconnect
--purge` deletes it with the rest, and a sync deletes an old one once nothing
waits for it. Demo reads and writes none.

## iOS note (IOS-024)

The iPhone and iPad app ([ADR 0012](0012-ios-app-architecture.md)) follows the
same reasoning. Its GRDB database (`stride.sqlite`, and `stride-demo.sqlite`
in demo mode, in `Application Support/Store`) has the same tables as Room v4
and is not encrypted by the app:

- **Data Protection class: `completeUntilFirstUserAuthentication`.** The files
  are encrypted by iOS with a key that is available from the first unlock
  after a restart. `NSFileProtectionComplete` was rejected because the
  background Garmin refresh (`BGAppRefreshTask`, IOS-032) runs while the
  device is locked and must write to the database; with `complete` it would
  fail. This matches the Keychain class chosen for the Garmin token
  (`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`, IOS-025).
- **Excluded from iCloud and device backup** (`isExcludedFromBackup` on the
  directory and on each file). App Review guideline 5.1.3 forbids storing
  personal health data in iCloud; as on Android, a new device starts empty
  and re-syncs from Garmin.
- `StrideStoreTests` asserts both attributes on the database file, so a
  regression fails the `iOS` workflow.

The residual risk is the same as on Android: a forensic image of an unlocked
device can read the data.
- The last illness check-in (#1134, #1135) is a file of its own in the same
  directory, `check-in.json`, with the same protection class and backup
  exclusion. It is never exported, sent or logged, and the demo's answer is
  only in memory. `CheckInStoreTests` checks this.

## The days eased for the weeks on plan (#1114)

The weeks on plan must not count a session left out on a day that was held,
stopped or eased. The phone notes those dates in a file of their own
(`stride_plan_days`), whatever eased them and never why. Next to the plan they
could still tell of an illness or pain answer, so the limits above hold for them
too: out of backups and device transfer, out of the JSON export, eight weeks at
most, and gone with "Delete all data". Deleting the answers removes the dates of
every week that is over. Those of the running week, and of a week that waits for
a sync, go once it is judged and the limit is reached or answers are deleted
again, and the app says so before it deletes. A finished Garmin, Health Connect
or Apple Health read is a sync, also without a new run. A log that never saw a
sync has none to wait for, so deleting the answers takes every week that is over.
The picture of a week that can be shared never says how much of the plan was
kept: a count missing from some weeks would tell of a held day.
The dates go before the answer does: if they cannot be removed, the
deletion fails and the answer is still there to try again. The eight weeks hold
for the real log in demo mode too. What stays is one word for each week: kept,
not kept or not counted.
