package com.axiom.bluevictron;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends AppCompatActivity {
    private static final File KEY_FILE = new File("/mnt/internal_slot1/victron.keys");

    private final Map<String, DeviceRow> devicesByAddress = new LinkedHashMap<>();
    private final List<String> deviceRows = new ArrayList<>();

    private BluetoothAdapter bluetoothAdapter;
    private BluetoothLeScanner bluetoothLeScanner;
    private ArrayAdapter<String> deviceListAdapter;
    private TextView emptyText;
    private Map<String, byte[]> advertisementKeys = new LinkedHashMap<>();
    private String keyFileStatus = "";
    private boolean isScanning;

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, @NonNull ScanResult result) {
            upsertDevice(result);
        }

        @Override
        public void onBatchScanResults(@NonNull List<ScanResult> results) {
            for (ScanResult result : results) {
                upsertDevice(result);
            }
        }

        @Override
        public void onScanFailed(int errorCode) {
            isScanning = false;
        }
    };

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                if (hasRequiredPermissions()) {
                    loadKeysAndStartScan();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        emptyText = findViewById(R.id.emptyText);
        ListView deviceList = findViewById(R.id.deviceList);

        deviceListAdapter = new ArrayAdapter<>(this, R.layout.list_item_device, R.id.deviceRowText, deviceRows);
        deviceList.setAdapter(deviceListAdapter);

        BluetoothManager bluetoothManager = getSystemService(BluetoothManager.class);
        bluetoothAdapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;

        renderEmptyState();
        enterImmersiveMode();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadKeysAndStartScan();
    }

    @Override
    protected void onPause() {
        stopScan();
        super.onPause();
    }

    private void loadKeysAndStartScan() {
        try {
            advertisementKeys = VictronKeyStore.load(KEY_FILE);
            keyFileStatus = getString(R.string.status_keys_loaded, advertisementKeys.size(), KEY_FILE.getAbsolutePath());
        } catch (IOException e) {
            advertisementKeys = new LinkedHashMap<>();
            keyFileStatus = getString(R.string.status_keys_unreadable, KEY_FILE.getAbsolutePath(), e.getMessage());
        }
        ensureScanStarted();
    }

    private void ensureScanStarted() {
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled()) {
            return;
        }
        if (!hasRequiredPermissions()) {
            permissionLauncher.launch(getRequiredPermissions());
            return;
        }
        startScan();
    }

    private boolean hasRequiredPermissions() {
        for (String permission : getRequiredPermissions()) {
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    private String[] getRequiredPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new String[] {
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT
            };
        }
        return new String[] { Manifest.permission.ACCESS_FINE_LOCATION };
    }

    @SuppressLint("MissingPermission")
    private void startScan() {
        stopScan();
        bluetoothLeScanner = bluetoothAdapter.getBluetoothLeScanner();
        if (bluetoothLeScanner == null) {
            return;
        }

        devicesByAddress.clear();
        deviceRows.clear();
        deviceListAdapter.notifyDataSetChanged();
        renderEmptyState();

        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build();

        bluetoothLeScanner.startScan(null, settings, scanCallback);
        isScanning = true;
    }

    @SuppressLint("MissingPermission")
    private void stopScan() {
        if (bluetoothLeScanner != null && isScanning) {
            bluetoothLeScanner.stopScan(scanCallback);
        }
        isScanning = false;
    }

    @SuppressLint("MissingPermission")
    private void upsertDevice(@NonNull ScanResult result) {
        ScanRecord scanRecord = result.getScanRecord();
        if (scanRecord == null) {
            return;
        }

        byte[] data = scanRecord.getManufacturerSpecificData(VictronInstantReadoutDecoder.VICTRON_COMPANY_ID);
        if (data == null || !VictronInstantReadoutDecoder.isVictronInstantReadout(data)) {
            return;
        }

        BluetoothDevice device = result.getDevice();
        String address = normalizeAddress(device.getAddress());
        String displayName = device.getName();
        if (displayName == null || displayName.trim().isEmpty()) {
            displayName = scanRecord.getDeviceName();
        }

        VictronInstantReadoutDecoder.Inspection inspection = VictronInstantReadoutDecoder.inspect(data);
        byte[] key = advertisementKeys.get(address);

        DeviceRow row;
        if (key == null) {
            row = DeviceRow.forMissingKey(displayName, address, result.getRssi(), inspection.productName);
        } else {
            try {
                VictronInstantReadoutDecoder.DecodedReadout decoded =
                        VictronInstantReadoutDecoder.decode(data, key, displayName, address, result.getRssi());
                row = DeviceRow.forDecoded(decoded);
            } catch (VictronInstantReadoutDecoder.KeyMismatchException e) {
                row = DeviceRow.forError(displayName, address, result.getRssi(), inspection.productName,
                        getString(R.string.error_key_mismatch));
            } catch (VictronInstantReadoutDecoder.DecodeException e) {
                row = DeviceRow.forError(displayName, address, result.getRssi(), inspection.productName, e.getMessage());
            }
        }

        devicesByAddress.put(address, row);
        rebuildDeviceRows();
    }

    private void rebuildDeviceRows() {
        deviceRows.clear();
        for (DeviceRow device : devicesByAddress.values()) {
            deviceRows.add(device.render(this));
        }
        deviceListAdapter.notifyDataSetChanged();
        renderEmptyState();
    }

    private void renderEmptyState() {
        emptyText.setVisibility(devicesByAddress.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void enterImmersiveMode() {
        View decorView = getWindow().getDecorView();
        decorView.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        );
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enterImmersiveMode();
        }
    }

    private static String normalizeAddress(String rawAddress) {
        return rawAddress.replace(":", "").replace("-", "").toLowerCase(Locale.US);
    }

    private static final class DeviceRow {
        private final String title;
        private final String address;
        private final int rssi;
        private final String productName;
        private final String primary;
        private final String secondary;

        private DeviceRow(String title, String address, int rssi, String productName, String primary, String secondary) {
            this.title = title;
            this.address = address;
            this.rssi = rssi;
            this.productName = productName;
            this.primary = primary;
            this.secondary = secondary;
        }

        private static DeviceRow forDecoded(VictronInstantReadoutDecoder.DecodedReadout decoded) {
            return new DeviceRow(
                    decoded.displayName,
                    decoded.address,
                    decoded.rssi,
                    decoded.productName,
                    decoded.primaryLine,
                    decoded.secondaryLine
            );
        }

        private static DeviceRow forMissingKey(String displayName, String address, int rssi, String productName) {
            String safeName = displayName == null || displayName.trim().isEmpty() ? productName : displayName;
            return new DeviceRow(
                    safeName,
                    address,
                    rssi,
                    productName,
                    "No advertisement key configured",
                    "Add this MAC to /mnt/internal_slot1/victron.keys"
            );
        }

        private static DeviceRow forError(String displayName, String address, int rssi, String productName, String error) {
            String safeName = displayName == null || displayName.trim().isEmpty() ? productName : displayName;
            return new DeviceRow(
                    safeName,
                    address,
                    rssi,
                    productName,
                    error,
                    productName
            );
        }

        private String render(MainActivity activity) {
            StringBuilder builder = new StringBuilder();
            builder.append(title).append('\n');
            builder.append(productName);
            String metricsLine = joinLineParts(
                    primary,
                    secondary,
                    activity.getString(R.string.device_rssi, rssi)
            );
            if (!metricsLine.isEmpty()) {
                builder.append('\n').append(metricsLine);
            }
            return builder.toString();
        }

        private static String joinLineParts(String... parts) {
            StringBuilder builder = new StringBuilder();
            for (String part : parts) {
                if (part == null || part.trim().isEmpty()) {
                    continue;
                }
                if (builder.length() > 0) {
                    builder.append("  |  ");
                }
                builder.append(part);
            }
            return builder.toString();
        }
    }
}
