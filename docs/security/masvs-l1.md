# OWASP MASVS v2 — L1 checklist for the Android app

The Stride Android app (solo Garmin MVP, [ADR 0010](../adr/0010-solo-garmin-mvp.md))
holds a long-lived Garmin Personal API key, health data (HR, HRV, sleep, weight)
and optionally an Anthropic key. **MASVS v2 L1** is our baseline (SEC-003). Each
control lists its status — **met**, **planned**, **accepted** (a gap we have
decided to live with, recorded in an ADR with its residual risk and the triggers
for revisiting it) or **n/a** — and the evidence that proves it. Update this
table in the same PR that changes a control.

| Control | Requirement (summary) | Status | Evidence |
|---|---|---|---|
| **MASVS-STORAGE-1** | Sensitive data is stored securely | accepted | Secrets: met. Garmin key, cached token and Anthropic key are encrypted with Tink AES-256-GCM; the keyset is wrapped by an Android Keystore master key (`core/datastore/.../SecretCipher.kt`). `SecretStoreTest.keyRoundTripsAndIsEncryptedAtRest` asserts no plaintext on disk. Health data: accepted. It lives in the app-private Room DB, unencrypted by decision ([ADR 0011](../adr/0011-android-local-db-encryption.md)); the residual risk is a rooted or forensically imaged device, and ADR 0011 lists the triggers for adopting SQLCipher. The last illness check-in (a symptom group and two dates) and the last pain check-in (area, strength, since when, the day, never the note) are in their own app-private DataStore file, `stride_checkin`, under the same decision (#1134, #1135). |
| **MASVS-STORAGE-2** | No sensitive data leaks (backups, logs, shared storage) | met | `allowBackup="false"`; `data_extraction_rules.xml` excludes everything from cloud backup and the database, secrets, keyset, coach conversation and health check-in files from device transfer (ADR 0011); `backup_rules.xml` excludes all for Android ≤ 11 (`ManifestSecurityTest`). No HTTP logging interceptor; `OkHttpGarminClientTest.keyAndTokenNeverAppearInErrorsLogsOrToString`. The health check-ins, illness and pain, are never logged, never shown in a notification or a widget, and left out of the coach's facts (`CheckInKeptTest`, `RepositoryCoachFactsSourceTest`). The saved answers are not in the export either. A plan the runner eased after a pain check-in is: with its eased days and the dates of the holds, but with "Check-in" for the reason, neutral session texts and no cause (`PainKeptTest`). Deleting the pain answer also makes the texts stored with the plan neutral. The export does hold what the runner typed about a run, the effort and the note. A phone-to-phone transfer moves the plan file as it is stored: with its eased days, the holds with their cause and, until the answer is deleted, the reason. Export uses the system file picker (SAF) only on user request. Files written to share (calendar, watch workouts, week pictures, pace bands) lie in the app's cache folder; "Delete all data" deletes them (`WipeCleanersTest`) and clears the map tile cache (`TileCacheCleanerTest`). |
| **MASVS-CRYPTO-1** | Strong, current cryptography | met | Tink `AES256_GCM` AEAD; no custom crypto. |
| **MASVS-CRYPTO-2** | Key management per best practice | met | Master key in Android Keystore (`android-keystore://stride_master_key`), never exported; ciphertext bound to its preference name via associated data. |
| **MASVS-AUTH-1** | Secure authentication/authorization protocols | met | Personal API key → 24 h bearer token exchange per Garmin's documented flow (`docs/garmin/personal-api.md`); token re-exchanged on expiry/401. |
| **MASVS-AUTH-2** | Secure local authentication | n/a | No app lock/local auth in the MVP (no accounts). |
| **MASVS-AUTH-3** | Additional auth for sensitive operations | n/a | No server-side sensitive operations; destructive local actions (disconnect, delete all data) require explicit confirmation. |
| **MASVS-NETWORK-1** | Secure network traffic | met | `network_security_config.xml` forbids cleartext; all endpoints are HTTPS (Garmin, Anthropic). `ManifestSecurityTest.cleartextTrafficIsNotPermitted`. |
| **MASVS-NETWORK-2** | Identity pinning for critical endpoints | n/a | Google discourages hard pinning (rotation breaks apps); system trust store only (see `docs/android/best-practices.md`). |
| **MASVS-PLATFORM-1** | IPC used securely | met | Stride exports `MainActivity` (launcher and `stride://` links) and `PermissionsRationaleActivity`, which Health Connect's permission screens open: fixed text that reads nothing, not even the intent. Its Android 14+ alias needs the system-only `START_VIEW_PERMISSION_USAGE`. Stride exports no content providers, services or broadcast receivers (`ManifestSecurityTest`); libraries add their own, such as the Health Connect client's `HealthDataSdkService`. |
| **MASVS-PLATFORM-2** | WebViews used securely | n/a | No WebView; Garmin Connect opens in Custom Tabs / the browser. |
| **MASVS-PLATFORM-3** | UI used securely | met | API key fields use password masking; no secrets in notifications or screenshots of the connect form beyond the masked field. |
| **MASVS-CODE-1** | Up-to-date platform version | met | targetSdk 36, minSdk 28 (`StrideSdk.kt`). |
| **MASVS-CODE-2** | Mechanism to enforce updates | planned | Obtainium tracks GitHub Releases (REL-008); no forced-update mechanism in a sideloaded MVP. |
| **MASVS-CODE-3** | No known-vulnerable components | met | Dependabot for Gradle (`.github/dependabot.yml`), dependency review and CodeQL in CI. |
| **MASVS-CODE-4** | Untrusted input is validated | met | Garmin JSON parsed leniently with typed failures (`GarminError.Parse`); FIT decoding returns `FitError` on corrupt/partial files (`FitParserTest`). |
| **MASVS-RESILIENCE-1..4** | Anti-tampering / reverse-engineering | n/a | L2/R only; out of scope for L1. R8 minification is enabled for release. |
| **MASVS-PRIVACY-1** | Minimal access to sensitive data | met | `INTERNET`, `ACCESS_NETWORK_STATE` and `POST_NOTIFICATIONS` (morning report); no location. Health Connect (INTEG-015) is off by default and read-only: exactly the types Stride reads, plus optional past data and background access (`ManifestSecurityTest.healthPermissionsAreExactlyTheOnesRead`). A refused type only leaves that part out. |
| **MASVS-PRIVACY-2** | Prevent identification of the user | met | No analytics, telemetry, crash reporting or accounts. Data stays on the device. |
| **MASVS-PRIVACY-3** | Transparency about data collection | met | Settings → About explains: "your data never leaves this device except to Garmin, and to Anthropic only if you enable the coach", and that the live route map loads tiles from OpenFreeMap, which reveals the map area viewed (MVP-021). |
| **MASVS-PRIVACY-4** | User control over their data | met | Disconnect (optionally deleting synced data), export as JSON, and "Delete all data" wiping Room, DataStore, keys and token (MVP-021). The saved illness and pain check-ins can also be deleted on their own; a cardiac stop first needs the runner's confirmation that a clinician has cleared them. Deleting synced data keeps them, as the runner typed them (`ExportAndWipeTest`). |

## iOS counterpart

The iPhone and iPad app (ADR 0012) keeps the same secrets in the Keychain
(`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`, never synchronisable;
`ios/Stride/Secrets/KeychainSecretStore.swift`, IOS-025), redacts them from
every description (`SecretStoreTests`), and ships a privacy manifest checked
by `scripts/ios-privacy-report.mjs`. See `ios/README.md`, "Secrets and privacy".

## How to verify
- `./android/gradlew -p android :app:testDebugUnitTest :app:testReleaseUnitTest` — manifest, network-security and backup-rule assertions (`ManifestSecurityTest`).
- `./android/gradlew -p android :core:datastore:testDebugUnitTest` — encrypted-at-rest round trips.
- `./android/gradlew -p android :core:garmin:test` — no key or token in errors, logs or `toString()`.
- `./android/gradlew -p android lintDebug` — Android Lint security checks run with warnings as errors.
