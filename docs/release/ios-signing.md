# iOS release signing and App Store Connect record

What App Store Connect and CI need to sign, upload and list the iPhone and
iPad app. The Android equivalent is [`signing.md`](signing.md). The
ready-to-paste App Privacy answers, export compliance answer and review notes
are in [`ios-app-store.md`](ios-app-store.md).

## Public values (not secrets)

| | |
|---|---|
| Bundle ID | `org.stride.app` |
| Team ID | _to be recorded when the Apple Developer Program membership is active (IOS-002, human task)_ |
| Privacy Policy URL | <https://github.com/jaypetez/stride/blob/main/docs/legal/ios-privacy.md> |
| App ID capabilities | **HealthKit**, with background delivery (IOS-090, `ios/Stride/Stride.entitlements`). No clinical records. The App Store provisioning profile must include it. |

The privacy policy is [`docs/legal/ios-privacy.md`](../legal/ios-privacy.md),
served from `main` by GitHub, so the URL is stable and needs no sign-in. The
app's AI coach consent screen links the same URL (`CoachText.privacyPolicyURL`
in `ios/Stride/Features/Coach/CoachText.swift`). If the policy moves (for
example to the domain from GOV-016), change the URL here, in App Store Connect
and in `CoachText.swift` in the same PR, and keep a redirect or a pointer at
the old path.

## CI signing secrets

_To be listed by IOS-003 (human task): each secret in the `ios-release`
environment, who can rotate it, and the certificate and profile expiry dates._
