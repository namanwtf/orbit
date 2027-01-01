// swift-tools-version:5.9
import PackageDescription

// OrbitKit is the non-UI half of the iPhone app: the pack contract, the pack
// store, the region/tile plumbing and the HUD model. It mirrors the Android
// app's plain-Kotlin logic (org.orbitmaps.app.packs, .map, .nav) and, like it,
// depends on nothing beyond the platform's standard library (Foundation) so it
// builds and unit-tests on any machine with a Swift toolchain — `swift test`
// here is the peer of the JVM unit tests that guard PackStore/PackManifest on
// Android. The map (MapLibre Native), route following (Ferrostar) and the
// shared guidance logic (the GuidanceCore XCFramework) are wired into the app
// target instead (see ../project.yml), because they need an Apple SDK to build.
let package = Package(
    name: "OrbitKit",
    platforms: [.iOS(.v15)],
    products: [
        .library(name: "OrbitKit", targets: ["OrbitKit"]),
    ],
    targets: [
        .target(name: "OrbitKit"),
        .testTarget(
            name: "OrbitKitTests",
            dependencies: ["OrbitKit"],
            resources: [.copy("Fixtures/packs.sample.json")]
        ),
    ]
)
