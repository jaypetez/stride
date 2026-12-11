# Stride for iPhone and iPad

The native SwiftUI app for iPhone and iPad, at parity with the Solo Garmin
Android app. The architecture is [ADR 0012](../docs/adr/0012-ios-app-architecture.md).

- SwiftUI, **iOS and iPadOS 18.0** minimum, Swift 6 language mode with
  complete strict concurrency (warnings are errors).
- Bundle ID `org.stride.app`, one universal target for iPhone and iPad.
- The Xcode project is **generated** from [`project.yml`](project.yml) with
  [XcodeGen](https://github.com/yonaskolb/XcodeGen). `Stride.xcodeproj` is
  git-ignored: change `project.yml`, never `project.pbxproj`.
- This is a standalone build, not part of the pnpm workspace.

## No core logic in Swift (hard rule)

Swift here is UI, platform I/O and presentation only. Every number (load,
CTL/ATL/TSB, zones, VDOT, paces, predictions, plans, re-plans) and every
number formatted as text comes from the shared Kotlin engine through the
`StrideEngine` facade package (`ios/Packages/StrideEngine`, added by IOS-014).
App code may only `import StrideEngine`, never the raw Kotlin module.

If a screen needs a number the engine does not expose, add an engine function
(TypeScript first for a science rule, then Kotlin, with a golden) and a facade
entry. Do not write the maths, the constants or a `NumberFormatter` in Swift.
A guard in `pnpm check` will scan `ios/**/*.swift` for this (IOS-015); review
sends such a PR back.

## Pinned toolchain

| Tool | Version | Where it is pinned |
|---|---|---|
| macOS runner image | `macos-26` | `.github/workflows/ios.yml` (`runs-on`) |
| Xcode | 26.6 (`/Applications/Xcode_26.6.app`), iOS 26 SDK | `.github/workflows/ios.yml` (`XCODE_APP`) |
| Swift | the compiler in that Xcode; Swift 6 language mode | `project.yml` (`SWIFT_VERSION`) |
| Simulators | iPhone 17 Pro, iPad Pro 13-inch (M5) | `.github/workflows/ios.yml` |
| XcodeGen | 2.49.1 (SHA-256 checked) | `.github/workflows/ios.yml` |
| SwiftLint | 0.65.1 (SHA-256 checked) | `.github/workflows/ios.yml` |
| swift-format | the one bundled with that Xcode (`xcrun swift-format`) | the Xcode pin |

An Xcode upgrade is its own PR that changes the image, `XCODE_APP` and this
table together, and keeps the `ios` workflow green. Apple's yearly minimum SDK
for uploads (each April) is the deadline for it. Swift packages, when they
arrive, are pinned to exact versions with a committed `Package.resolved`.

## Commands

Run them from `ios/` on a Mac with the pinned Xcode selected
(`sudo xcode-select -s /Applications/Xcode_26.6.app`).

| Command | What it does |
|---|---|
| `xcodegen generate` | Generate `Stride.xcodeproj` from `project.yml`. Run it after every pull and every `project.yml` change. |
| `xcodebuild build -project Stride.xcodeproj -scheme Stride -destination 'platform=iOS Simulator,name=iPhone 17 Pro' CODE_SIGNING_ALLOWED=NO` | Build the app for the iPhone simulator. |
| `xcodebuild test -project Stride.xcodeproj -scheme Stride -destination 'platform=iOS Simulator,name=iPhone 17 Pro' CODE_SIGNING_ALLOWED=NO` | Unit tests (Swift Testing, `StrideTests`) and UI tests (XCUITest, `StrideUITests`) on an iPhone. |
| `xcodebuild test -project Stride.xcodeproj -scheme Stride -destination 'platform=iOS Simulator,name=iPad Pro 13-inch (M5)' CODE_SIGNING_ALLOWED=NO` | The same tests on an iPad. |
| `xcodebuild test ... -only-testing:StrideTests` | Only the unit tests (any destination above). |
| `swiftlint lint --strict` | SwiftLint ([`.swiftlint.yml`](.swiftlint.yml)); any warning fails. |
| `xcrun swift-format lint --strict --recursive Stride StrideTests StrideUITests` | swift-format check ([`.swift-format`](.swift-format)); any finding fails. |
| `xcrun swift-format format --in-place --recursive Stride StrideTests StrideUITests` | Apply swift-format. |
| Snapshots | Not yet: snapshot tests and their `record-snapshots` CI input arrive with IOS-021/IOS-022. No one records locally; CI records and commits baselines. |

## Without a Mac

Development is on Windows: no iOS build or test runs locally. Every iOS claim
is proven by the **`iOS` GitHub Actions workflow** (`.github/workflows/ios.yml`)
on the pinned macOS image, and the PR links that run. It runs on PRs that
touch `ios/**` or the workflow: XcodeGen, SwiftLint, swift-format, then
`xcodebuild test` on the iPhone and the iPad simulator, uploading the
`.xcresult` bundles when something fails. Iterate with pushes and
`gh run view <id> --log-failed`.

## Layout

```
project.yml            XcodeGen spec: targets, settings, the Stride scheme
Stride/                the app target
  App/                 @main StrideApp and the root view (a placeholder for now)
  Info.plist           launch screen, orientations, scene manifest, export compliance
StrideTests/           unit tests (Swift Testing), hosted in the app
StrideUITests/         UI tests (XCUITest)
.swiftlint.yml         SwiftLint rules
.swift-format          swift-format rules
```

## Info.plist requirements

- `UILaunchScreen`: the launch screen (the brand version arrives with IOS-022).
- `UISupportedInterfaceOrientations~ipad`: all four orientations, and no
  `UIRequiresFullScreen`, so iPad scenes are resizable (TN3192).
- `UIApplicationSceneManifest` with `UIApplicationSupportsMultipleScenes`:
  multiple windows on iPad.
- `ITSAppUsesNonExemptEncryption = NO`: the app only uses HTTPS.

`StrideTests/AppConfigurationTests.swift` asserts each of these on the built app.
