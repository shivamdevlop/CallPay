package com.example.ble;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.ParcelUuid;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.example.R;
import com.example.data.local.AppDatabase;
import com.example.data.local.entity.TransactionEntity;
import com.example.model.PaymentPayload;
import com.example.security.KeystoreManager;
import com.example.sync.SyncManager;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Merchant BLE Background Service.
 * Hosts the GATT Server and advertises the CallPay POS Beacon.
 * Receives incoming customer payment tokens, verifies Keystore cryptographic signatures,
 * persists the IOU into the Room Database Vault, and automatically enqueues WorkManager sync.
 */
public class BleTransferService extends Service {

    private static final String TAG = "BleTransferService";
    private static final String CHANNEL_ID = "CallPayBleChannel";
    private static final int NOTIFICATION_ID = 1001;

    public static final String ACTION_TRANSACTION_RECEIVED = "com.example.ACTION_TRANSACTION_RECEIVED";
    public static final String EXTRA_PAYLOAD_JSON = "extra_payload_json";
    public static final String EXTRA_IS_VALID = "extra_is_valid";

    private final IBinder mBinder = new LocalBinder();
    private BluetoothManager mBluetoothManager;
    private BluetoothAdapter mBluetoothAdapter;
    private BluetoothLeAdvertiser mAdvertiser;
    private BluetoothGattServer mGattServer;
    private boolean mIsAdvertising = false;

    public class LocalBinder extends Binder {
        public BleTransferService getService() {
            return BleTransferService.this;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        mBluetoothManager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        if (mBluetoothManager != null) {
            mBluetoothAdapter = mBluetoothManager.getAdapter();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, buildForegroundNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } else {
            startForeground(NOTIFICATION_ID, buildForegroundNotification());
        }
        startGattServerAndAdvertising();
        return START_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return mBinder;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "CallPay Merchant Terminal",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Broadcasting BLE terminal to accept offline payments");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    private Notification buildForegroundNotification() {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("CallPay Merchant POS Active")
                .setContentText("Accepting offline BLE cryptographic payments")
                .setSmallIcon(R.drawable.ic_terminal)
                .setOngoing(true)
                .build();
    }

    @SuppressLint("MissingPermission")
    public void startGattServerAndAdvertising() {
        if (mBluetoothAdapter == null || !mBluetoothAdapter.isEnabled()) {
            Log.w(TAG, "Bluetooth not enabled. Cannot start BLE GATT server.");
            return;
        }

        // Setup GATT Server
        mGattServer = mBluetoothManager.openGattServer(this, mGattServerCallback);
        if (mGattServer == null) {
            Log.e(TAG, "Unable to create GATT Server.");
            return;
        }

        BluetoothGattService service = new BluetoothGattService(
                CallPayBleManager.SERVICE_UUID,
                BluetoothGattService.SERVICE_TYPE_PRIMARY
        );

        BluetoothGattCharacteristic paymentCharacteristic = new BluetoothGattCharacteristic(
                CallPayBleManager.CHARACTERISTIC_UUID,
                BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE | BluetoothGattCharacteristic.PERMISSION_READ
        );

        service.addCharacteristic(paymentCharacteristic);
        mGattServer.addService(service);

        // Start BLE Advertising with strict 31-byte packet size compliance
        mAdvertiser = mBluetoothAdapter.getBluetoothLeAdvertiser();
        if (mAdvertiser == null) {
            Log.e(TAG, "Device does not support BLE Advertising.");
            return;
        }

        AdvertiseSettings settings = new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(true)
                .setTimeout(0)
                .build();

        // Primary advertising packet: Service UUID only (18 bytes <= 31 bytes limit)
        AdvertiseData data = new AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .setIncludeTxPowerLevel(false)
                .addServiceUuid(new ParcelUuid(CallPayBleManager.SERVICE_UUID))
                .build();

        // Scan response packet: Device Name
        AdvertiseData scanResponse = new AdvertiseData.Builder()
                .setIncludeDeviceName(true)
                .build();

        mAdvertiser.startAdvertising(settings, data, scanResponse, mAdvertiseCallback);
        mIsAdvertising = true;
        Log.d(TAG, "BLE Advertising started for CallPay POS Terminal.");
    }

    private final AdvertiseCallback mAdvertiseCallback = new AdvertiseCallback() {
        @Override
        public void onStartSuccess(AdvertiseSettings settingsInEffect) {
            super.onStartSuccess(settingsInEffect);
            Log.d(TAG, "BLE POS Advertising successfully started!");
        }

        @Override
        public void onStartFailure(int errorCode) {
            super.onStartFailure(errorCode);
            Log.e(TAG, "BLE POS Advertising failed with error: " + errorCode);
            mIsAdvertising = false;
        }
    };

    private final BluetoothGattServerCallback mGattServerCallback = new BluetoothGattServerCallback() {
        @Override
        public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
            super.onConnectionStateChange(device, status, newState);
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                Log.d(TAG, "Customer device connected to POS GATT Server: " + device.getAddress());
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.d(TAG, "Customer device disconnected from POS GATT Server: " + device.getAddress());
            }
        }

        @Override
        public void onMtuChanged(BluetoothDevice device, int mtu) {
            super.onMtuChanged(device, mtu);
            Log.d(TAG, "GATT Server MTU negotiated with client to: " + mtu);
        }

        @Override
        public void onExecuteWrite(BluetoothDevice device, int requestId, boolean execute) {
            super.onExecuteWrite(device, requestId, execute);
            if (mGattServer != null) {
                mGattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null);
            }
        }

        private final java.util.Map<BluetoothDevice, StringBuilder> mDeviceBuffers = new java.util.concurrent.ConcurrentHashMap<>();

        @Override
        @SuppressLint("MissingPermission")
        public void onCharacteristicWriteRequest(
                BluetoothDevice device,
                int requestId,
                BluetoothGattCharacteristic characteristic,
                boolean preparedWrite,
                boolean responseNeeded,
                int offset,
                byte[] value
        ) {
            super.onCharacteristicWriteRequest(device, requestId, characteristic, preparedWrite, responseNeeded, offset, value);

            if (CallPayBleManager.CHARACTERISTIC_UUID.equals(characteristic.getUuid())) {
                String chunk = new String(value, StandardCharsets.UTF_8);
                Log.d(TAG, "Received BLE chunk (" + value.length + " bytes) from " + device.getAddress());

                if (responseNeeded) {
                    mGattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value);
                }

                StringBuilder buffer = mDeviceBuffers.computeIfAbsent(device, k -> new StringBuilder());

                if (chunk.startsWith("{")) {
                    buffer.setLength(0);
                }
                buffer.append(chunk);

                String candidateJson = buffer.toString().trim();
                if (candidateJson.startsWith("{") && candidateJson.endsWith("}")) {
                    PaymentPayload payload = PaymentPayload.fromJson(candidateJson);
                    if (payload != null) {
                        Log.d(TAG, "Successfully reconstructed full payment payload from BLE chunks: " + payload.getTransactionId());
                        buffer.setLength(0);
                        mDeviceBuffers.remove(device);
                        processIncomingPaymentToken(candidateJson);
                    }
                }
            }
        }
    };

    /**
     * Verifies the cryptographic token and persists to Room database with SYNC_PENDING status.
     */
    public void processIncomingPaymentToken(String payloadJson) {
        PaymentPayload payload = PaymentPayload.fromJson(payloadJson);
        if (payload == null) {
            Log.e(TAG, "Malformed payment payload received.");
            return;
        }

        // Mathematically verify Keystore cryptographic signature
        String canonicalString = payload.getCanonicalSigningString();
        boolean isValid = KeystoreManager.getInstance().verifySignature(
                canonicalString,
                payload.getSignature(),
                payload.getPublicKey()
        );

        Log.d(TAG, "Transaction " + payload.getTransactionId() + " cryptographic validity: " + isValid);

        // Persist to Room Database on ExecutorService
        TransactionEntity entity = new TransactionEntity(
                payload.getTransactionId(),
                payload.getMerchantId(),
                payload.getCustomerId(),
                payload.getAmount(),
                payload.getTimestamp(),
                payload.getSignature(),
                payload.getPublicKey(),
                isValid ? TransactionEntity.STATUS_SYNC_PENDING : TransactionEntity.STATUS_SYNC_FAILED,
                payloadJson,
                System.currentTimeMillis(),
                null,
                payload.getMerchantName(),
                payload.getCustomerName(),
                0
        );

        AppDatabase.databaseWriteExecutor.execute(() -> {
            AppDatabase.getInstance(getApplicationContext()).transactionDao().insert(entity);
            Log.d(TAG, "Transaction saved to Vault with status: " + entity.getSyncStatus());

            // If valid, schedule WorkManager deferred sync
            if (isValid) {
                SyncManager.enqueueImmediateSync(getApplicationContext());
            }
        });

        // Broadcast to UI
        Intent broadcast = new Intent(ACTION_TRANSACTION_RECEIVED);
        broadcast.putExtra(EXTRA_PAYLOAD_JSON, payloadJson);
        broadcast.putExtra(EXTRA_IS_VALID, isValid);
        broadcast.setPackage(getPackageName());
        sendBroadcast(broadcast);
    }

    @Override
    @SuppressLint("MissingPermission")
    public void onDestroy() {
        if (mIsAdvertising && mAdvertiser != null) {
            try {
                mAdvertiser.stopAdvertising(mAdvertiseCallback);
            } catch (Exception ignored) {}
        }
        if (mGattServer != null) {
            try {
                mGattServer.close();
            } catch (Exception ignored) {}
        }
        super.onDestroy();
    }
}
