package com.axiom.bluevictron;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends AppCompatActivity {
    private static final long SCAN_WINDOW_MS = 10000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, DeviceRow> devicesByAddress = new LinkedHashMap<>();
    private final List<String> deviceRows = new ArrayList<>();
    private final Runnable stopScanTask = this::stopScan;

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
            statusText.setText(getString(R.string.status_scan_failed, errorCode));
        }
    };

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                if (hasRequiredPermissions()) {
                    startScan();
                } else {
                    statusText.setText(R.string.status_permissions_required);
                }
            });

    private BluetoothAdapter bluetoothAdapter;
    private BluetoothLeScanner bluetoothLeScanner;
    private ArrayAdapter<String> deviceListAdapter;
    private TextView statusText;
    private TextView emptyText;
    private boolean isScanning;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText = findViewById(R.id.statusText);
        emptyText = findViewById(R.id.emptyText);
        ListView deviceList = findViewById(R.id.deviceList);
        Button rescanButton = findViewById(R.id.rescanButton);

        deviceListAdapter = new ArrayAdapter<>(this, R.layout.list_item_device, R.id.deviceRowText, deviceRows);
        deviceList.setAdapter(deviceListAdapter);

        BluetoothManager bluetoothManager = getSystemService(BluetoothManager.class);
        bluetoothAdapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;

        rescanButton.setOnClickListener(v -> ensureScanStarted());
        renderEmptyState();
        enterImmersiveMode();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ensureScanStarted();
    }

    @Override
    protected void onPause() {
        stopScan();
        super.onPause();
    }

    private void ensureScanStarted() {
        if (bluetoothAdapter == null) {
            statusText.setText(R.string.status_bluetooth_unavailable);
            return;
        }
        if (!bluetoothAdapter.isEnabled()) {
            statusText.setText(R.string.status_bluetooth_disabled);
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
            statusText.setText(R.string.status_bluetooth_unavailable);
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
        statusText.setText(R.string.status_scanning);
        handler.postDelayed(stopScanTask, SCAN_WINDOW_MS);
    }

    @SuppressLint("MissingPermission")
    private void stopScan() {
        handler.removeCallbacks(stopScanTask);
        if (bluetoothLeScanner != null && isScanning) {
            bluetoothLeScanner.stopScan(scanCallback);
        }
        if (isScanning) {
            statusText.setText(devicesByAddress.isEmpty()
                    ? getString(R.string.status_no_devices)
                    : getString(R.string.status_scan_complete, devicesByAddress.size()));
        }
        isScanning = false;
    }

    @SuppressLint("MissingPermission")
    private void upsertDevice(@NonNull ScanResult result) {
        BluetoothDevice device = result.getDevice();
        String address = device.getAddress();
        String name = device.getName();
        if (name == null || name.trim().isEmpty()) {
            name = getString(R.string.unknown_device);
        }

        devicesByAddress.put(address, new DeviceRow(name, address, result.getRssi()));
        rebuildDeviceRows();
    }

    private void rebuildDeviceRows() {
        deviceRows.clear();
        for (DeviceRow device : devicesByAddress.values()) {
            deviceRows.add(String.format(
                    Locale.US,
                    "%s\n%s  |  %s",
                    device.name,
                    getString(R.string.device_address, device.address),
                    getString(R.string.device_rssi, device.rssi)
            ));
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

    private static final class DeviceRow {
        private final String name;
        private final String address;
        private final int rssi;

        private DeviceRow(String name, String address, int rssi) {
            this.name = name;
            this.address = address;
            this.rssi = rssi;
        }
    }
}
