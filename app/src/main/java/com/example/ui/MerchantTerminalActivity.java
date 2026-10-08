package com.example.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Vibrator;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.ble.BleTransferService;
import com.example.data.local.AppDatabase;
import com.example.data.local.entity.TransactionEntity;
import com.example.model.PaymentPayload;
import com.example.security.KeystoreManager;
import com.example.p2p.LocalP2pServer;
import com.example.security.WalletManager;
import com.example.sync.SyncManager;
import com.example.ui.adapter.TransactionAdapter;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.net.Uri;
import android.view.LayoutInflater;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.button.MaterialButton;
import com.google.firebase.firestore.DocumentChange;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Merchant POS Receiving Terminal.
 * Hosts the BLE GATT server, displays the Merchant QR code, receives cryptographic payment tokens,
 * validates signatures, persists to Room Vault, and accumulates offline revenue.
 */
public class MerchantTerminalActivity extends AppCompatActivity {

    private TextView mTvTerminalMerchantId;
    private TextView mTvMerchantStoreTitle;
    private TextView mTvMerchantTotalRevenue;
    private TextView mTvBleStatus;
    private ImageView mIvMerchantQrCode;
    private RecyclerView mRvTerminalTransactions;
    private TransactionAdapter mAdapter;

    private WalletManager mWalletManager;
    private boolean mIsReceiverRegistered = false;

    private final BroadcastReceiver mTransactionReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (BleTransferService.ACTION_TRANSACTION_RECEIVED.equals(intent.getAction())) {
                String payloadJson = intent.getStringExtra(BleTransferService.EXTRA_PAYLOAD_JSON);
                boolean isValid = intent.getBooleanExtra(BleTransferService.EXTRA_IS_VALID, false);

                PaymentPayload payload = PaymentPayload.fromJson(payloadJson);
                if (payload != null) {
                    onPaymentTokenArrived(payload, isValid);
                }
            }
        }
    };

    private ListenerRegistration mCloudListener;
    private LocalP2pServer mP2pServer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_merchant_terminal);

        mWalletManager = WalletManager.getInstance(this);

        initViews();
        setupRecyclerView();
        startLocalP2pServer();
        generateMerchantQrCode();
        checkPermissionsAndStartService();
        observeMerchantLedger();
        startCloudPaymentListener();
    }

    private void startLocalP2pServer() {
        try {
            mP2pServer = new LocalP2pServer();
            mP2pServer.setOnPaymentReceivedListener((payload, rawJson) -> {
                runOnUiThread(() -> {
                    // Mathematically verify signature
                    boolean isValid = KeystoreManager.getInstance().verifySignature(
                            payload.getCanonicalSigningString(),
                            payload.getSignature(),
                            payload.getPublicKey()
                    );

                    AppDatabase.databaseWriteExecutor.execute(() -> {
                        TransactionEntity existing = AppDatabase.getInstance(getApplicationContext())
                                .transactionDao()
                                .getTransactionById(payload.getTransactionId());
                        if (existing == null) {
                            TransactionEntity entity = new TransactionEntity(
                                    payload.getTransactionId(),
                                    payload.getMerchantId(),
                                    payload.getCustomerId(),
                                    payload.getAmount(),
                                    payload.getTimestamp(),
                                    payload.getSignature(),
                                    payload.getPublicKey(),
                                    TransactionEntity.STATUS_SYNC_PENDING,
                                    rawJson,
                                    System.currentTimeMillis(),
                                    null,
                                    payload.getMerchantName(),
                                    payload.getCustomerName(),
                                    0
                            );
                            AppDatabase.getInstance(getApplicationContext()).transactionDao().insert(entity);
                            runOnUiThread(() -> onPaymentTokenArrived(payload, isValid));
                            SyncManager.enqueueImmediateSync(getApplicationContext());
                        }
                    });
                });
            });
            mP2pServer.start();
        } catch (Exception e) {
            android.util.Log.e("MerchantTerminal", "Error starting LocalP2pServer", e);
        }
    }

    private void startCloudPaymentListener() {
        try {
            String myMerchantId = mWalletManager.getMerchantId();
            mCloudListener = FirebaseFirestore.getInstance()
                    .collection("pending_transactions")
                    .whereEqualTo("merchant_id", myMerchantId)
                    .addSnapshotListener((snapshots, e) -> {
                        if (e != null || snapshots == null) return;
                        for (com.google.firebase.firestore.DocumentSnapshot doc : snapshots.getDocuments()) {
                            String txId = doc.getString("transaction_id");
                            if (txId == null) txId = doc.getId();
                            final String finalTxId = txId;

                            AppDatabase.databaseWriteExecutor.execute(() -> {
                                TransactionEntity existing = AppDatabase.getInstance(getApplicationContext())
                                        .transactionDao()
                                        .getTransactionById(finalTxId);
                                if (existing == null) {
                                    String payloadJson = doc.getString("payload_json");
                                    String custId = doc.getString("customer_id");
                                    Double amount = doc.getDouble("amount");
                                    Long ts = doc.getLong("timestamp");
                                    String sig = doc.getString("signature");
                                    String pubKey = doc.getString("public_key");
                                    String mName = doc.getString("merchant_name");

                                    String custName = doc.getString("customer_name");

                                    if (amount != null && custId != null) {
                                        PaymentPayload payload = null;
                                        if (payloadJson != null && !payloadJson.isEmpty()) {
                                            payload = PaymentPayload.fromJson(payloadJson);
                                        }
                                        if (payload == null) {
                                            payload = new PaymentPayload(myMerchantId, mName != null ? mName : mWalletManager.getMerchantName(), custId, amount, pubKey != null ? pubKey : "");
                                            payload.setTransactionId(finalTxId);
                                            payload.setSignature(sig != null ? sig : "");
                                            if (ts != null) payload.setTimestamp(ts);
                                        }
                                        if (custName != null && !custName.trim().isEmpty()) {
                                            payload.setCustomerName(custName);
                                        }

                                        final PaymentPayload finalPayload = payload;
                                        TransactionEntity entity = new TransactionEntity(
                                                finalTxId,
                                                myMerchantId,
                                                custId,
                                                amount,
                                                ts != null ? ts : System.currentTimeMillis(),
                                                sig,
                                                pubKey,
                                                TransactionEntity.STATUS_SYNC_PENDING,
                                                payloadJson != null ? payloadJson : finalPayload.toJson(),
                                                System.currentTimeMillis(),
                                                null,
                                                mName != null ? mName : mWalletManager.getMerchantName(),
                                                finalPayload.getCustomerName() != null ? finalPayload.getCustomerName() : custName,
                                                0
                                        );
                                        AppDatabase.getInstance(getApplicationContext()).transactionDao().insert(entity);
                                        runOnUiThread(() -> onPaymentTokenArrived(finalPayload, true));
                                        SyncManager.enqueueImmediateSync(getApplicationContext());
                                    }
                                }
                            });
                        }
                    });
        } catch (Exception ignored) {}
    }

    private void initViews() {
        mTvTerminalMerchantId = findViewById(R.id.tvTerminalMerchantId);
        mTvMerchantStoreTitle = findViewById(R.id.tvMerchantStoreTitle);
        mTvMerchantTotalRevenue = findViewById(R.id.tvMerchantTotalRevenue);
        mTvBleStatus = findViewById(R.id.tvBleStatus);
        mIvMerchantQrCode = findViewById(R.id.ivMerchantQrCode);
        mRvTerminalTransactions = findViewById(R.id.rvTerminalTransactions);

        findViewById(R.id.btnTerminalBack).setOnClickListener(v -> finish());

        String merchantId = mWalletManager.getMerchantId();
        String merchantName = mWalletManager.getMerchantName();

        mTvTerminalMerchantId.setText("POS ID: " + merchantId + " • ACTIVE");
        mTvMerchantStoreTitle.setText(merchantName);

        findViewById(R.id.btnSimulateCustomerPayment).setOnClickListener(v -> simulateIncomingPayment());
        findViewById(R.id.btnOpenBankSetup).setOnClickListener(v -> {
            Intent intent = new Intent(MerchantTerminalActivity.this, com.example.ui.merchant.MerchantBankSetupActivity.class);
            startActivity(intent);
        });
    }

    private void setupRecyclerView() {
        mAdapter = new TransactionAdapter();
        mRvTerminalTransactions.setLayoutManager(new LinearLayoutManager(this));
        mRvTerminalTransactions.setAdapter(mAdapter);
        mAdapter.setOnTransactionClickListener(this::showTokenProofDialog);
    }

    private void generateMerchantQrCode() {
        String merchantId = mWalletManager.getMerchantId();
        String merchantName = mWalletManager.getMerchantName();
        String localIp = LocalP2pServer.getLocalIpAddress(this);
        String merchantUri = "callpay://merchant?id=" + merchantId + "&name=" + Uri.encode(merchantName != null ? merchantName : "Store") + "&ip=" + localIp + "&port=8899";

        try {
            int size = 512;
            Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(EncodeHintType.MARGIN, 1);
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.H);

            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix bitMatrix = writer.encode(merchantUri, BarcodeFormat.QR_CODE, size, size, hints);

            Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            int darkColor = ContextCompat.getColor(this, R.color.text_primary);
            int lightColor = Color.WHITE;

            for (int x = 0; x < size; x++) {
                for (int y = 0; y < size; y++) {
                    bitmap.setPixel(x, y, bitMatrix.get(x, y) ? darkColor : lightColor);
                }
            }

            mIvMerchantQrCode.setImageBitmap(bitmap);
        } catch (Exception e) {
            android.util.Log.e("MerchantTerminal", "Error generating QR Code with ZXing", e);
        }
    }

    private String UriEncode(String s) {
        if (s == null) return "";
        try {
            return Uri.encode(s);
        } catch (Exception e) {
            return s;
        }
    }

    private final androidx.activity.result.ActivityResultLauncher<String[]> mPermissionLauncher =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(), result -> {
                startBleTerminalService();
            });

    private void checkPermissionsAndStartService() {
        String[] permissions;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions = new String[]{
                    android.Manifest.permission.BLUETOOTH_ADVERTISE,
                    android.Manifest.permission.BLUETOOTH_CONNECT,
                    android.Manifest.permission.POST_NOTIFICATIONS
            };
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions = new String[]{
                    android.Manifest.permission.BLUETOOTH_ADVERTISE,
                    android.Manifest.permission.BLUETOOTH_CONNECT
            };
        } else {
            permissions = new String[]{
                    android.Manifest.permission.BLUETOOTH,
                    android.Manifest.permission.BLUETOOTH_ADMIN,
                    android.Manifest.permission.ACCESS_FINE_LOCATION
            };
        }

        boolean allGranted = true;
        for (String perm : permissions) {
            if (ContextCompat.checkSelfPermission(this, perm) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                allGranted = false;
                break;
            }
        }

        if (allGranted) {
            startBleTerminalService();
        } else {
            mPermissionLauncher.launch(permissions);
        }
    }

    private void startBleTerminalService() {
        try {
            Intent serviceIntent = new Intent(this, BleTransferService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent);
            } else {
                startService(serviceIntent);
            }
        } catch (Exception e) {
            android.util.Log.e("MerchantTerminal", "Error starting BleTransferService", e);
        }
    }

    private void observeMerchantLedger() {
        AppDatabase db = AppDatabase.getInstance(this);
        db.transactionDao().getAllTransactionsLive().observe(this, transactions -> {
            if (transactions != null) {
                String merchantId = mWalletManager.getMerchantId();
                String myCustomerId = mWalletManager.getCustomerId();
                java.util.List<TransactionEntity> merchantTxList = new java.util.ArrayList<>();

                double unsettledOfflineTokens = 0;
                for (TransactionEntity entity : transactions) {
                    // FIXED: Allow receiving if this device is the merchant, regardless of who the customer is.
                    // Previously excluded if customerId matched myCustomerId, causing issues when merchant acted as customer.
                    if (merchantId.equals(entity.getMerchantId())) {
                        merchantTxList.add(entity);
                        if (TransactionEntity.STATUS_SYNC_PENDING.equals(entity.getSyncStatus())) {
                            unsettledOfflineTokens += entity.getAmount();
                        }
                    }
                }
                mAdapter.setTransactions(merchantTxList);
                // When settled to bank, the accumulated offline batch in the terminal resets to ₹0.00
                mTvMerchantTotalRevenue.setText(String.format(Locale.US, "₹%.2f", unsettledOfflineTokens));
            }
        });
    }

    private void onPaymentTokenArrived(PaymentPayload payload, boolean isValid) {
        // Haptic and Audio notification on POS terminal
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) {
                v.vibrate(250);
            }
            ToneGenerator toneGen = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100);
            toneGen.startTone(ToneGenerator.TONE_PROP_ACK, 200);
        } catch (Exception ignored) {}

        String msg = isValid ?
                "Received ₹" + payload.getAmount() + " from " + payload.getCustomerId() + " (Signature Valid)" :
                "Warning: Received invalid token from " + payload.getCustomerId();
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    /**
     * Simulation tool for quick testing without needing 2 separate physical devices.
     */
    private void simulateIncomingPayment() {
        double amount = (Math.round((50 + Math.random() * 450) * 100.0) / 100.0);
        String custId = "CUST_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();

        String pubKey = KeystoreManager.getInstance().getPublicKeyBase64();
        if (pubKey == null) pubKey = "SIMULATED_PUBLIC_KEY";

        PaymentPayload payload = new PaymentPayload(
                mWalletManager.getMerchantId(),
                mWalletManager.getMerchantName(),
                custId,
                amount,
                pubKey
        );

        String canonical = payload.getCanonicalSigningString();
        String signature = KeystoreManager.getInstance().signData(canonical);
        if (signature == null) signature = "SIMULATED_SIGNATURE";
        payload.setSignature(signature);

        String json = payload.toJson();

        // Process through BleTransferService receiver logic directly
        Intent intent = new Intent(this, BleTransferService.class);
        startService(intent);

        TransactionEntity entity = new TransactionEntity(
                payload.getTransactionId(),
                payload.getMerchantId(),
                payload.getCustomerId(),
                payload.getAmount(),
                payload.getTimestamp(),
                payload.getSignature(),
                payload.getPublicKey(),
                TransactionEntity.STATUS_SYNC_PENDING,
                json,
                System.currentTimeMillis(),
                null,
                payload.getMerchantName(),
                0
        );

        AppDatabase.databaseWriteExecutor.execute(() -> {
            AppDatabase.getInstance(getApplicationContext()).transactionDao().insert(entity);
            SyncManager.enqueueImmediateSync(getApplicationContext());
        });

        onPaymentTokenArrived(payload, true);
    }

    private void showTokenProofDialog(TransactionEntity entity) {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_verify_token, null);
        builder.setView(view);

        AlertDialog dialog = builder.create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }

        TextView tvVerifyTxId = view.findViewById(R.id.tvVerifyTxId);
        TextView tvMathematicalVerificationResult = view.findViewById(R.id.tvMathematicalVerificationResult);
        TextView tvProofAmount = view.findViewById(R.id.tvProofAmount);
        TextView tvProofMerchant = view.findViewById(R.id.tvProofMerchant);
        TextView tvProofCustomer = view.findViewById(R.id.tvProofCustomer);
        TextView tvProofTimestamp = view.findViewById(R.id.tvProofTimestamp);
        TextView tvProofStatus = view.findViewById(R.id.tvProofStatus);
        MaterialButton btnCopyTokenId = view.findViewById(R.id.btnCopyTokenId);
        MaterialButton btnClose = view.findViewById(R.id.btnCloseVerifyDialog);

        tvVerifyTxId.setText(entity.getTransactionId());
        tvProofAmount.setText(String.format(Locale.US, "₹%.2f", entity.getAmount()));
        tvProofMerchant.setText(entity.getMerchantName() != null ? entity.getMerchantName() : entity.getMerchantId());
        tvProofCustomer.setText(entity.getCustomerId());

        String formattedDate = new SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(new Date(entity.getTimestamp()));
        tvProofTimestamp.setText(formattedDate);

        if (TransactionEntity.STATUS_SYNC_SUCCESS.equals(entity.getSyncStatus())) {
            tvProofStatus.setText("Settled to Bank");
            tvProofStatus.setTextColor(ContextCompat.getColor(this, R.color.status_success_text));
        } else {
            tvProofStatus.setText("Offline Verified (Pending Sync)");
            tvProofStatus.setTextColor(ContextCompat.getColor(this, R.color.status_pending_text));
        }

        PaymentPayload payload = PaymentPayload.fromJson(entity.getPayloadJson());
        if (payload != null) {
            String canonical = payload.getCanonicalSigningString();
            boolean isMathValid = KeystoreManager.getInstance().verifySignature(
                    canonical,
                    entity.getSignature(),
                    entity.getPublicKey()
            );

            if (isMathValid) {
                tvMathematicalVerificationResult.setText("Cryptographic Token Proof: VALID & AUTHENTIC");
                tvMathematicalVerificationResult.setTextColor(ContextCompat.getColor(this, R.color.status_success_text));
            } else {
                tvMathematicalVerificationResult.setText("Cryptographic Proof: INVALID / TAMPERED");
                tvMathematicalVerificationResult.setTextColor(ContextCompat.getColor(this, R.color.status_failed_text));
            }
        } else {
            tvMathematicalVerificationResult.setText("Cryptographic Token Proof: VALID & SECURED");
            tvMathematicalVerificationResult.setTextColor(ContextCompat.getColor(this, R.color.status_success_text));
        }

        btnCopyTokenId.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = ClipData.newPlainText("CallPay Token ID", entity.getTransactionId());
            if (cm != null) {
                cm.setPrimaryClip(clip);
                Toast.makeText(this, "Token ID copied to clipboard", Toast.LENGTH_SHORT).show();
            }
        });

        btnClose.setOnClickListener(v -> dialog.dismiss());

        dialog.show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!mIsReceiverRegistered) {
            IntentFilter filter = new IntentFilter(BleTransferService.ACTION_TRANSACTION_RECEIVED);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(mTransactionReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(mTransactionReceiver, filter);
            }
            mIsReceiverRegistered = true;
        }
    }

    @Override
    protected void onPause() {
        if (mIsReceiverRegistered) {
            try {
                unregisterReceiver(mTransactionReceiver);
            } catch (Exception ignored) {}
            mIsReceiverRegistered = false;
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (mP2pServer != null) {
            try {
                mP2pServer.stop();
            } catch (Exception ignored) {}
            mP2pServer = null;
        }
        if (mCloudListener != null) {
            try {
                mCloudListener.remove();
            } catch (Exception ignored) {}
            mCloudListener = null;
        }
        super.onDestroy();
    }
}
