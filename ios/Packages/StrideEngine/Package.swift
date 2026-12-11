// swift-tools-version:6.0
// The StrideEngine facade package (ADR 0012 §4, IOS-014). See README.md.
//
// `StrideEngineKt` is the shared Kotlin engine (android/core/model, core:science, core:shared) as a static
// XCFramework. It is built by Gradle on macOS (`./build-xcframework.sh`) into Frameworks/, which is git-ignored:
// the framework is a CI artifact, never committed. `StrideEngine` wraps it in plain Swift types; it is the only
// module app code may import (`pnpm guard:ios` fails on `import StrideEngineKt` anywhere else).
import PackageDescription

let package = Package(
    name: "StrideEngine",
    platforms: [.iOS(.v18)],
    products: [
        .library(name: "StrideEngine", targets: ["StrideEngine"])
    ],
    targets: [
        .binaryTarget(name: "StrideEngineKt", path: "Frameworks/StrideEngineKt.xcframework"),
        .target(
            name: "StrideEngine",
            dependencies: ["StrideEngineKt"],
            resources: [.copy("PrivacyInfo.xcprivacy")]
        ),
        .testTarget(
            name: "StrideEngineTests",
            // The tests also reach the Kotlin framework directly, but only for EngineGoldenFixtures (the engine's own
            // golden fixtures); every engine call under test goes through the StrideEngine facade.
            dependencies: ["StrideEngine", "StrideEngineKt"]
        ),
    ]
)
