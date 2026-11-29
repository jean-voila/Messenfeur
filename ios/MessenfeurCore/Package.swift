// swift-tools-version: 6.2
// The Rust core and its generated Swift bindings. Run scripts/core-ios.sh to rebuild them.

import PackageDescription

let package = Package(
    name: "MessenfeurCore",
    platforms: [.iOS(.v26)],
    products: [
        .library(name: "MessenfeurCore", targets: ["MessenfeurCore"]),
    ],
    targets: [
        .binaryTarget(name: "MessenfeurCoreFFIRaw", path: "Frameworks/MessenfeurCoreFFIRaw.xcframework"),
        .target(
            name: "MessenfeurCore",
            dependencies: ["MessenfeurCoreFFIRaw"],
            swiftSettings: [.swiftLanguageMode(.v5)]
        ),
    ]
)
