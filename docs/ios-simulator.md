# iOS simulator

Use an Apple silicon Mac with full Xcode, XcodeGen, Go and the `aarch64-apple-ios` and
`aarch64-apple-ios-sim` Rust targets. Install Xcode’s system components with
`xcodebuild -runFirstLaunch`. In Xcode’s Components settings, install the runtime that
contains the intended iPhone model. The iPhone 18 Pro device type used for interface checks
is available in the standard iOS 27.0 simulator runtime.

## Build and launch

```sh
xcode-select -p
xcodebuild -version
xcrun simctl list runtimes available
xcrun simctl list devicetypes | rg 'iPhone 18 Pro'
scripts/ios.sh simulator

SIMULATOR_ID="$(xcrun simctl create 'Messenfeur iPhone 18 Pro' \
  com.apple.CoreSimulator.SimDeviceType.iPhone-18-Pro \
  com.apple.CoreSimulator.SimRuntime.iOS-27-0)"
xcrun simctl bootstatus "$SIMULATOR_ID" -b

APP_STAGE="$(mktemp -d /private/tmp/messenfeur-sim.XXXXXX)"
ditto ios/build/DerivedData/Build/Products/Debug-iphonesimulator/Messenfeur.app \
  "$APP_STAGE/Messenfeur.app"
xcrun simctl install "$SIMULATOR_ID" "$APP_STAGE/Messenfeur.app"
xcrun simctl launch "$SIMULATOR_ID" fr.messenfeur
```

Reuse `SIMULATOR_ID` for subsequent builds. Verify its model and OS in
`xcrun simctl list devices` or Xcode’s Device Hub before testing. Open Device Hub from
Xcode’s developer tools to interact with the phone. For visual fixtures, use synthetic
conversations in a demo app with a distinct bundle identifier. Use the same simulator ID
for installing, testing and capturing. `simctl status_bar` can give the captures a
consistent time and status. Save a PNG to an absolute, writable path before moving it.

```sh
xcrun simctl status_bar "$SIMULATOR_ID" override --time '9:41' \
  --dataNetwork wifi --wifiMode active --wifiBars 3 --batteryState discharging --batteryLevel 100
xcrun simctl io "$SIMULATOR_ID" screenshot "$APP_STAGE/screen.png"
```

For XCTest, copy the `.xctestrun`, main app and runner app into a local temporary directory
while preserving their relative paths. Then run `xcodebuild -xctestrun` with
`-destination "id=$SIMULATOR_ID" -parallel-testing-enabled NO test-without-building`.
Export screenshots with `xcrun xcresulttool export attachments` once the test result is complete.

## External volumes and startup errors

Xcode, the repository, build products and development caches can live on an external SSD.
Keep Apple's installed private frameworks in their system location, and keep the simulator
runtime and device data in their standard local locations. A symlink from the system
framework location to a removable volume can cause macOS to deny CoreSimulatorService
access to its own executables. The error may appear as a missing `dyld` library even when
the file is present. `log show --last 10m --predicate 'subsystem == "com.apple.TCC"'` and
CoreSimulator crash reports can distinguish a volume access denial from a missing runtime.

Use Apple's first-launch setup to repair the system components on the startup disk. Restart
Xcode and Simulator afterwards. If a freshly installed runtime was remounted during its
first boot, quit the tools, use `xcrun simctl runtime scan-and-mount`, and create a fresh test
device against the available runtime. Keep existing devices and their data intact. If the
app or XCTest runner stalls while installing from an external path, stage only the signed
app bundles and the test configuration locally as shown above. Leave other build outputs
on the SSD.

[Apple's instructions for installing Xcode components](https://developer.apple.com/documentation/xcode/downloading-and-installing-additional-xcode-components)
