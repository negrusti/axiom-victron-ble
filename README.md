# Axiom BlueVictron

Minimal Android BLE scanner app for an embedded `800x480` landscape display.

## Target

- Android 6.0 compatible via `minSdk 23`
- Full-screen landscape UI
- Native Android Bluetooth LE scan APIs

## Behavior

- Requests the runtime permissions needed for BLE scanning
- Starts a scan when the activity resumes
- Lists discovered BLE devices with name, MAC address, and RSSI
- Stops the active scan when the activity pauses

## Notes

- Android 12+ requires `BLUETOOTH_SCAN` and `BLUETOOTH_CONNECT`
- Android 6-11 uses location permission for BLE discovery
- The app has not been built in this workspace unless you run Gradle locally
