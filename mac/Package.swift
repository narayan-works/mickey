// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "PixMickey",
    platforms: [
        .macOS(.v14)
    ],
    products: [
        .library(name: "PixMickeyCore", targets: ["PixMickeyCore"]),
        .executable(name: "PixMickey", targets: ["PixMickeyApp"])
    ],
    targets: [
        .target(
            name: "PixMickeyCore",
            path: "Sources/PixMickeyCore"
        ),
        .executableTarget(
            name: "PixMickeyApp",
            dependencies: ["PixMickeyCore"],
            path: "Sources/PixMickeyApp"
        ),
        .testTarget(
            name: "PixMickeyCoreTests",
            dependencies: ["PixMickeyCore"],
            path: "Tests/PixMickeyCoreTests"
        )
    ]
)
