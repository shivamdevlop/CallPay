package com.example.ble;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;

import androidx.annotation.NonNull;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * CallPay BLE Client Manager.
 * Handles BLE Scanning for Merchant Terminals, MTU negotiation (up to 512 bytes),
 * payload chunking for large RSA cryptographic tokens, and reliable transmission.
 */
public class CallPayBleManager {

    private static final String TAG = "CallPayBleManager";

    public static final UUID SERVICE_UUID = UUID.fromString("0000ca11-0000-1000-8000-00805f9b34fb");
    public static final UUID CHARACTERISTIC_UUID = UUID.fromString("0000ca12-0000-1000-8000-00805f9b34fb");
    public static final UUID ACK_CHARACTERISTIC_UUID = UUID.fromString("0000ca13-0000-1000-8000-00805f9b34fb");

    public interface BleTransferCallback {
        void onTransferStarted();
        void onProgress(int percentage, String status);
        void onTransferSuccess(String transactionId);
        void onTransferFailed(String error);
    }

    private final Context mContext;
    private final BluetoothAdapter mBluetoothAdapter;
    private BluetoothGatt mBluetoothGatt;
    private BluetoothLeScanner mScanner;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private boolean mIsScanning = false;

    private String mTargetMerchantId;
    private String mPayloadToSend;
    private String mTransactionId;
    private BleTransferCallback mCallback;

    public CallPayBleManager(Context context) {
        this.mContext = context.getApplicationContext();
        BluetoothManager bluetoothManager = (BluetoothManager) mContext.getSystemService(Context.BLUETOOTH_SERVICE);
        this.mBluetoothAdapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;
    }

    public boolean isBluetoothSupported() {
        return mBluetoothAdapter != null;
    }

    public boolean isBluetoothEnabled() {
        return mBluetoothAdapter != null && mBluetoothAdapter.isEnabled();
    }

    /**
     * Connects to nearby merchant terminal and transfers the signed cryptographic payment token.
     */
    @SuppressLint("MissingPermission")
    public void sendPaymentToken(
            @NonNull String merchantId,
            @NonNull String transactionId,
            @NonNull String jsonPayload,
            @NonNull BleTransferCallback callback
    ) {
        this.mTargetMerchantId = merchantId;
        this.mTransactionId = transactionId;
        this.mPayloadToSend = jsonPayload;
        this.mCallback = callback;

        if (!isBluetoothEnabled()) {
            callback.onTransferFailed("Bluetooth is disabled. Please enable Bluetooth for offline P2P transfer.");
            return;
        }

        callback.onTransferStarted();
        callback.onProgress(10, "Scanning for Merchant POS BLE beacon...");

        startScanForMerchant();
    }

    @SuppressLint("MissingPermission")
    public synchronized void closeGatt() {
        if (mBluetoothGatt != null) {
            try {
                mBluetoothGatt.disconnect();
                mBluetoothGatt.close();
            } catch (Exception ignored) {}
            mBluetoothGatt = null;
        }
        mServicesDiscovered = false;
        mTargetCharacteristic = null;
    }

    private void notifyFailure(String error) {
        stopScan();
        closeGatt();
        if (mCallback != null) {
            BleTransferCallback cb = mCallback;
            mCallback = null;
            mHandler.post(() -> cb.onTransferFailed(error));
        }
    }

    private void notifySuccess(String txId) {
        stopScan();
        closeGatt();
        if (mCallback != null) {
            BleTransferCallback cb = mCallback;
            mCallback = null;
            mHandler.post(() -> {
                cb.onProgress(100, "Token confirmed by Merchant Terminal!");
                cb.onTransferSuccess(txId);
            });
        }
    }

    @SuppressLint("MissingPermission")
    private void startScanForMerchant() {
        try {
            mScanner = mBluetoothAdapter.getBluetoothLeScanner();
            if (mScanner == null) {
                notifyFailure("BLE Scanner not available on this device.");
                return;
            }

            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build();

            mIsScanning = true;
            // Use null filter list to bypass OEM hardware 128-bit filter drop bugs
            mScanner.startScan(null, settings, mScanCallback);

            // Timeout scan after 10 seconds
            mHandler.postDelayed(() -> {
                if (mIsScanning) {
                    stopScan();
                    notifyFailure("Merchant terminal not found via BLE in range. Ensure Merchant POS is active.");
                }
            }, 10000);

        } catch (Exception e) {
            Log.e(TAG, "Error starting BLE scan", e);
            notifyFailure("Scan error: " + e.getMessage());
        }
    }

    @SuppressLint("MissingPermission")
    public void stopScan() {
        if (mIsScanning && mScanner != null) {
            try {
                mScanner.stopScan(mScanCallback);
            } catch (Exception ignored) {}
            mIsScanning = false;
        }
    }

    private final ScanCallback mScanCallback = new ScanCallback() {
        @Override
        @SuppressLint("MissingPermission")
        public void onScanResult(int callbackType, ScanResult result) {
            super.onScanResult(callbackType, result);
            if (!mIsScanning) return;

            BluetoothDevice device = result.getDevice();
            android.bluetooth.le.ScanRecord record = result.getScanRecord();

            boolean match = false;
            if (record != null && record.getServiceUuids() != null) {
                for (ParcelUuid u : record.getServiceUuids()) {
                    if (SERVICE_UUID.equals(u.getUuid())) {
                        match = true;
                        break;
                    }
                }
            }

            if (!match && record != null && record.getDeviceName() != null) {
                String devName = record.getDeviceName();
                if (devName.contains("CallPay") || devName.contains("Merchant") || devName.contains("Terminal")) {
                    match = true;
                }
            }

            if (!match && device.getName() != null) {
                String devName = device.getName();
                if (devName.contains("CallPay") || devName.contains("Merchant") || devName.contains("Terminal")) {
                    match = true;
                }
            }

            if (match) {
                Log.d(TAG, "Discovered Matching CallPay BLE Device: " + device.getAddress() + ", RSSI: " + result.getRssi());
                stopScan();
                if (mCallback != null) {
                    mCallback.onProgress(30, "Found Merchant POS! Establishing GATT connection...");
                }
                connectToDevice(device);
            }
        }

        @Override
        public void onScanFailed(int errorCode) {
            super.onScanFailed(errorCode);
            mIsScanning = false;
            notifyFailure("BLE Scan failed with error code: " + errorCode);
        }
    };

    private final List<byte[]> mPendingChunks = new ArrayList<>();
    private int mCurrentChunkIndex = 0;
    private BluetoothGattCharacteristic mTargetCharacteristic;
    private boolean mServicesDiscovered = false;

    @SuppressLint("MissingPermission")
    private void connectToDevice(BluetoothDevice device) {
        closeGatt(); // Release any previous connection first
        mServicesDiscovered = false;
        mBluetoothGatt = device.connectGatt(mContext, false, mGattCallback, BluetoothDevice.TRANSPORT_LE);
    }

    private final BluetoothGattCallback mGattCallback = new BluetoothGattCallback() {
        @Override
        @SuppressLint("MissingPermission")
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                Log.d(TAG, "Connected to Merchant GATT Server. Requesting MTU and discovering services...");
                if (mCallback != null) {
                    mHandler.post(() -> mCallback.onProgress(50, "Connected. Discovering POS Services..."));
                }
                gatt.requestMtu(512);

                // Fallback service discovery in case onMtuChanged is delayed
                mHandler.postDelayed(() -> {
                    if (!mServicesDiscovered && mBluetoothGatt != null) {
                        try {
                            mBluetoothGatt.discoverServices();
                        } catch (Exception ignored) {}
                    }
                }, 350);

            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.d(TAG, "Disconnected from Merchant GATT Server.");
                closeGatt();
            }
        }

        @Override
        @SuppressLint("MissingPermission")
        public void onMtuChanged(BluetoothGatt gatt, int mtu, int status) {
            Log.d(TAG, "MTU changed to: " + mtu + ", status: " + status);
            if (!mServicesDiscovered) {
                mServicesDiscovered = true;
                if (mCallback != null) {
                    mHandler.post(() -> mCallback.onProgress(65, "Discovering CallPay GATT services..."));
                }
                gatt.discoverServices();
            }
        }

        @Override
        @SuppressLint("MissingPermission")
        public void onServicesDiscovered(BluetoothGatt gatt, int status) {
            mServicesDiscovered = true;
            if (status == BluetoothGatt.GATT_SUCCESS) {
                BluetoothGattService service = gatt.getService(SERVICE_UUID);
                if (service != null) {
                    BluetoothGattCharacteristic charac = service.getCharacteristic(CHARACTERISTIC_UUID);
                    if (charac != null) {
                        mTargetCharacteristic = charac;
                        if (mCallback != null) {
                            mHandler.post(() -> mCallback.onProgress(80, "Writing encrypted token to Merchant terminal..."));
                        }
                        startChunkedTransmission(gatt, charac, mPayloadToSend);
                        return;
                    }
                }
            }
            notifyFailure("Failed to discover CallPay payment characteristic on terminal.");
        }

        @Override
        @SuppressLint("MissingPermission")
        public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                mCurrentChunkIndex++;
                if (mCurrentChunkIndex < mPendingChunks.size()) {
                    // Send next chunk
                    int progress = 80 + (int) ((mCurrentChunkIndex / (float) mPendingChunks.size()) * 18);
                    if (mCallback != null) {
                        mHandler.post(() -> mCallback.onProgress(progress, "Transmitting token chunk " + (mCurrentChunkIndex + 1) + "/" + mPendingChunks.size()));
                    }
                    byte[] nextChunk = mPendingChunks.get(mCurrentChunkIndex);
                    characteristic.setValue(nextChunk);
                    gatt.writeCharacteristic(characteristic);
                } else {
                    Log.d(TAG, "All token chunks written successfully!");
                    notifySuccess(mTransactionId);
                }
            } else {
                notifyFailure("GATT Characteristic write failed with status: " + status);
            }
        }
    };

    @SuppressLint("MissingPermission")
    private void startChunkedTransmission(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, String payload) {
        mPendingChunks.clear();
        mCurrentChunkIndex = 0;

        byte[] allBytes = payload.getBytes(StandardCharsets.UTF_8);
        int chunkSize = 160; // Safe chunk size for negotiated BLE MTUs
        for (int i = 0; i < allBytes.length; i += chunkSize) {
            int end = Math.min(allBytes.length, i + chunkSize);
            mPendingChunks.add(Arrays.copyOfRange(allBytes, i, end));
        }

        if (!mPendingChunks.isEmpty()) {
            byte[] firstChunk = mPendingChunks.get(0);
            characteristic.setValue(firstChunk);
            characteristic.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            gatt.writeCharacteristic(characteristic);
        }
    }
}
