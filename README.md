# Axiom BlueVictron

Android app for Victron BLE instant readout on an embedded landscape display.

## Behavior

- Scans for Victron manufacturer advertisements
- Loads BLE advertisement decryption keys from `/mnt/internal_slot1/victron.keys`
- Decrypts and renders instant readout payloads for:
  - battery monitor / SmartShunt
  - solar charger
  - inverter
  - DC-DC converter
  - Orion XS
- Shows missing-key and key-mismatch states per device

## Key file format

Store one device per line in `/mnt/internal_slot1/victron.keys`.

Preferred format:

```text
aabbccddeeff=00112233445566778899aabbccddeeff
112233445566=ffeeddccbbaa99887766554433221100
```

Accepted separators:

- `=`
- `@`
- whitespace
- optional `:` or `-` inside the MAC address

Comments beginning with `#` are ignored.

## Getting keys

Use the per-device BLE advertisement key from VictronConnect or another trusted source that exposes the Victron advertisement key for the device. The app expects the raw 16-byte AES key as 32 hex characters.

## Notes

- Android 12+ requires `BLUETOOTH_SCAN` and `BLUETOOTH_CONNECT`
- Android 6-11 uses location permission for BLE discovery
- The key file path must be readable by the app process on the target device
