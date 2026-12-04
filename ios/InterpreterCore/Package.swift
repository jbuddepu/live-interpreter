// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "InterpreterCore",
    platforms: [
        .iOS(.v16),
        .macOS(.v13),
    ],
    products: [
        .library(name: "InterpreterCore", targets: ["InterpreterCore"]),
        .executable(name: "InterpreterVectorRunner", targets: ["InterpreterVectorRunner"]),
    ],
    targets: [
        .target(name: "InterpreterCore"),
        .executableTarget(
            name: "InterpreterVectorRunner",
            dependencies: ["InterpreterCore"]
        ),
        .testTarget(
            name: "InterpreterCoreTests",
            dependencies: ["InterpreterCore"]
        ),
    ]
)
