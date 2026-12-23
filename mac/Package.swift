// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "Mickey",
    platforms: [
        .macOS(.v14)
    ],
    products: [
        .library(name: "MickeyCore", targets: ["MickeyCore"]),
        .executable(name: "Mickey", targets: ["MickeyApp"])
    ],
    targets: [
        .target(
            name: "MickeyCore",
            path: "Sources/MickeyCore"
        ),
        .executableTarget(
            name: "MickeyApp",
            dependencies: ["MickeyCore"],
            path: "Sources/MickeyApp"
        ),
        .testTarget(
            name: "MickeyCoreTests",
            dependencies: ["MickeyCore"],
            path: "Tests/MickeyCoreTests"
        )
    ]
)
