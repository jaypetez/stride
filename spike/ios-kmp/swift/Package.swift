// swift-tools-version:6.0
// THROWAWAY spike for IOS-001 / ADR 0012. The workflow copies the XCFramework built by Gradle into
// Frameworks/ and the golden file into the test resources before `xcodebuild test`; neither is committed.
import PackageDescription

let package = Package(
    name: "StrideEngineSpike",
    platforms: [.iOS(.v18)],
    products: [
        .library(name: "StrideEngineSpikeKit", targets: ["StrideEngineSpikeKit"]),
    ],
    targets: [
        .binaryTarget(name: "StrideEngineSpike", path: "Frameworks/StrideEngineSpike.xcframework"),
        .target(name: "StrideEngineSpikeKit", dependencies: ["StrideEngineSpike"]),
        .testTarget(
            name: "StrideEngineSpikeTests",
            dependencies: ["StrideEngineSpikeKit", "StrideEngineSpike"],
            resources: [.copy("Resources/daniels-paces.json")]
        ),
    ]
)
