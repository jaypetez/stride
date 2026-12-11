// swift-tools-version:6.0
// THROWAWAY spike (ADR 0012), option B: consumes the Swift package that `exportReleaseSwiftPackage`
// generates in ../SwiftPackage/Release (never committed).
import PackageDescription

let package = Package(
    name: "SwiftExportSpike",
    platforms: [.iOS(.v18)],
    products: [
        .library(name: "SwiftExportKit", targets: ["SwiftExportKit"]),
    ],
    dependencies: [
        .package(path: "../SwiftPackage/Release"),
    ],
    targets: [
        .target(
            name: "SwiftExportKit",
            dependencies: [.product(name: "StrideEngineSwiftLibrary", package: "Release")]
        ),
        .testTarget(
            name: "SwiftExportTests",
            dependencies: ["SwiftExportKit", .product(name: "StrideEngineSwiftLibrary", package: "Release")],
            resources: [.copy("Resources/daniels-paces.json")]
        ),
    ]
)
