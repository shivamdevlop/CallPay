package com.example.scanner;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.example.R;
import com.example.ble.CallPayBleManager;
import com.example.data.local.AppDatabase;
import com.example.data.local.entity.TransactionEntity;
import com.example.model.PaymentPayload;
import com.example.p2p.LocalP2pClient;
import com.example.security.KeystoreManager;
import com.example.security.WalletManager;
import com.example.sync.SyncManager;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Offline CameraX & ML Kit QR Scanner.
 * Detects merchant QR codes without internet, initiates Android Keystore offline token signing,
 * performs atomic wallet deductions, and transmits the signed token via BLE.
 */
public class ScannerActivity extends AppCompatActivity implements QrCodeAnalyzer.OnQrCodeScannedListener {

    private static final String TAG = "ScannerActivity";

    private PreviewView mPreviewView;
    private ImageView mBtnFlash;
    private boolean mIsFlashOn = false;
    private Camera mCamera;
    private ProcessCameraProvider mCameraProvider;
    private QrCodeAnalyzer mAnalyzer;
    private ExecutorService mCameraExecutor;
    private CallPayBleManager mBleManager;
    private WalletManager mWalletManager;

    private AlertDialog mCurrentPaymentDialog;

    private final ActivityResultLauncher<String[]> mPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                Boolean cameraGranted = result.get(Manifest.permission.CAMERA);
                if (Boolean.TRUE.equals(cameraGranted)) {
                    startCamera();
                } else {
                    Toast.makeText(this, "Camera permission is required to scan merchant QR codes", Toast.LENGTH_LONG).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_scanner);

        mPreviewView = findViewById(R.id.previewView);
        mBtnFlash = findViewById(R.id.btnFlash);
        mCameraExecutor = Executors.newSingleThreadExecutor();
        mBleManager = new CallPayBleManager(this);
        mWalletManager = WalletManager.getInstance(this);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        mBtnFlash.setOnClickListener(v -> toggleFlash());

        // Start scanning laser line animation
        View viewLaser = findViewById(R.id.viewLaserLine);
        if (viewLaser != null) {
            float distance = 110f * getResources().getDisplayMetrics().density;
            android.animation.ObjectAnimator animator = android.animation.ObjectAnimator.ofFloat(
                    viewLaser, "translationY", -distance, distance);
            animator.setDuration(1800);
            animator.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            animator.setRepeatMode(android.animation.ValueAnimator.REVERSE);
            animator.start();
        }

        checkAndRequestPermissions();
    }

    private void checkAndRequestPermissions() {
        String[] permissions;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions = new String[]{
                    Manifest.permission.CAMERA,
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_ADVERTISE
            };
        } else {
            permissions = new String[]{
                    Manifest.permission.CAMERA,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.BLUETOOTH,
                    Manifest.permission.BLUETOOTH_ADMIN
            };
        }

        boolean allGranted = true;
        for (String perm : permissions) {
            if (ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
                allGranted = false;
                break;
            }
        }

        if (allGranted) {
            startCamera();
        } else {
            mPermissionLauncher.launch(permissions);
        }
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> cameraProviderFuture =
                ProcessCameraProvider.getInstance(this);

        cameraProviderFuture.addListener(() -> {
            try {
                mCameraProvider = cameraProviderFuture.get();

                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(mPreviewView.getSurfaceProvider());

                mAnalyzer = new QrCodeAnalyzer(this);

                ImageAnalysis imageAnalysis = new ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build();
                imageAnalysis.setAnalyzer(mCameraExecutor, mAnalyzer);

                CameraSelector cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA;
                mCameraProvider.unbindAll();
                mCamera = mCameraProvider.bindToLifecycle(
                        this,
                        cameraSelector,
                        preview,
                        imageAnalysis
                );

            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "Error starting CameraX", e);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void toggleFlash() {
        if (mCamera != null && mCamera.getCameraInfo().hasFlashUnit()) {
            mIsFlashOn = !mIsFlashOn;
            mCamera.getCameraControl().enableTorch(mIsFlashOn);
            mBtnFlash.setImageResource(mIsFlashOn ? R.drawable.ic_flash_on : R.drawable.ic_flash_off);
        }
    }

    @Override
    public void onQrCodeScanned(String rawValue) {
        runOnUiThread(() -> {
            // Trigger haptic vibration
            try {
                Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                if (v != null) {
                    v.vibrate(100);
                }
            } catch (Exception ignored) {}

            parseAndShowPaymentDialog(rawValue);
        });
    }

    private void parseAndShowPaymentDialog(String rawValue) {
        if (rawValue == null || rawValue.trim().isEmpty()) {
            if (mAnalyzer != null) mAnalyzer.setScanningEnabled(true);
            return;
        }

        String merchantId = "MERCHANT_TERMINAL";
        String merchantName = "Merchant Store";
        String merchantIp = "";
        int merchantPort = 8899;
        String initialAmount = "";

        try {
            if (rawValue.startsWith("callpay://") || rawValue.startsWith("http://") || rawValue.startsWith("https://")) {
                Uri uri = Uri.parse(rawValue);
                String idParam = uri.getQueryParameter("id");
                String nameParam = uri.getQueryParameter("name");
                String ipParam = uri.getQueryParameter("ip");
                String portParam = uri.getQueryParameter("port");
                String amountParam = uri.getQueryParameter("amount");
                if (amountParam == null || amountParam.isEmpty()) {
                    amountParam = uri.getQueryParameter("am");
                }

                if (idParam != null && !idParam.isEmpty()) merchantId = idParam;
                if (nameParam != null && !nameParam.isEmpty()) merchantName = nameParam;
                if (ipParam != null && !ipParam.isEmpty()) merchantIp = ipParam;
                if (portParam != null && !portParam.isEmpty()) {
                    try { merchantPort = Integer.parseInt(portParam); } catch (Exception ignored) {}
                }
                if (amountParam != null && !amountParam.isEmpty()) {
                    try {
                        double parsed = Double.parseDouble(amountParam);
                        if (parsed > 0) initialAmount = String.format(Locale.US, "%.2f", parsed);
                    } catch (Exception ignored) {}
                }
            } else if (rawValue.startsWith("upi://")) {
                Uri uri = Uri.parse(rawValue);
                String pa = uri.getQueryParameter("pa");
                String pn = uri.getQueryParameter("pn");
                String am = uri.getQueryParameter("am");
                if (pa != null && !pa.isEmpty()) merchantId = pa;
                if (pn != null && !pn.isEmpty()) merchantName = pn;
                if (am != null && !am.isEmpty()) {
                    try {
                        double parsed = Double.parseDouble(am);
                        if (parsed > 0) initialAmount = String.format(Locale.US, "%.2f", parsed);
                    } catch (Exception ignored) {}
                }
            } else {
                merchantId = rawValue.trim();
                merchantName = "Store (" + merchantId + ")";
            }
        } catch (Exception e) {
            merchantId = rawValue;
        }

        showOfflinePaymentDialog(merchantId, merchantName, merchantIp, merchantPort, initialAmount);
    }

    private void showOfflinePaymentDialog(String merchantId, String merchantName, String merchantIp, int merchantPort, String initialAmount) {
        if (mCurrentPaymentDialog != null && mCurrentPaymentDialog.isShowing()) {
            return;
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_offline_payment, null);
        builder.setView(view);
        builder.setCancelable(false);

        mCurrentPaymentDialog = builder.create();
        if (mCurrentPaymentDialog.getWindow() != null) {
            mCurrentPaymentDialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }

        TextView tvDialogMerchantName = view.findViewById(R.id.tvDialogMerchantName);
        TextView tvDialogMerchantId = view.findViewById(R.id.tvDialogMerchantId);
        TextView tvDialogAvailableBalance = view.findViewById(R.id.tvDialogAvailableBalance);
        TextInputEditText etAmount = view.findViewById(R.id.etAmount);
        LinearLayout layoutTransferProgress = view.findViewById(R.id.layoutTransferProgress);
        TextView tvTransferStatus = view.findViewById(R.id.tvTransferStatus);
        MaterialButton btnCancel = view.findViewById(R.id.btnCancelPayment);
        MaterialButton btnConfirm = view.findViewById(R.id.btnConfirmPayOffline);

        tvDialogMerchantName.setText(merchantName);
        tvDialogMerchantId.setText("Merchant ID: " + merchantId);
        tvDialogAvailableBalance.setText(String.format(Locale.US, "₹%.2f", mWalletManager.getBalance()));

        // No default amount: empty by default so user directly enters their desired amount
        if (initialAmount != null && !initialAmount.isEmpty()) {
            etAmount.setText(initialAmount);
            etAmount.setSelection(initialAmount.length());
        } else {
            etAmount.setText("");
        }

        // Auto-focus amount field and open soft keyboard
        etAmount.postDelayed(() -> {
            etAmount.requestFocus();
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(etAmount, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            }
        }, 200);

        // Optional preset quick chips if user wants quick tap
        view.findViewById(R.id.chip50).setOnClickListener(v -> { etAmount.setText("50.00"); etAmount.setSelection(5); });
        view.findViewById(R.id.chip100).setOnClickListener(v -> { etAmount.setText("100.00"); etAmount.setSelection(6); });
        view.findViewById(R.id.chip250).setOnClickListener(v -> { etAmount.setText("250.00"); etAmount.setSelection(6); });
        view.findViewById(R.id.chip500).setOnClickListener(v -> { etAmount.setText("500.00"); etAmount.setSelection(6); });

        btnCancel.setOnClickListener(v -> {
            mCurrentPaymentDialog.dismiss();
            if (mAnalyzer != null) {
                mAnalyzer.setScanningEnabled(true);
            }
        });

        final String finalMerchantId = merchantId;
        final String finalMerchantName = merchantName;
        final String finalMerchantIp = merchantIp;
        final int finalMerchantPort = merchantPort;

        btnConfirm.setOnClickListener(v -> {
            // Check connectivity prerequisites
            android.bluetooth.BluetoothAdapter btAdapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
            boolean isBtEnabled = btAdapter != null && btAdapter.isEnabled();
            
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.NetworkInfo activeNetwork = cm.getActiveNetworkInfo();
            boolean isInternetEnabled = activeNetwork != null && activeNetwork.isConnectedOrConnecting();

            if (!isBtEnabled && !isInternetEnabled) {
                new AlertDialog.Builder(this)
                        .setTitle("Payment Required")
                        .setMessage("Please turn on either Bluetooth or Internet to proceed with the payment.")
                        .setPositiveButton("OK", null)
                        .show();
                return;
            }

            String amountStr = etAmount.getText() != null ? etAmount.getText().toString().trim() : "";
            double amount = 0;
            try {
                amount = Double.parseDouble(amountStr);
            } catch (Exception e) {
                Toast.makeText(ScannerActivity.this, "Please enter a valid payment amount", Toast.LENGTH_SHORT).show();
                return;
            }

            if (amount <= 0) {
                Toast.makeText(ScannerActivity.this, "Payment amount must be greater than zero", Toast.LENGTH_SHORT).show();
                return;
            }

            double currentBal = mWalletManager.getBalance();
            if (amount > currentBal) {
                Toast.makeText(ScannerActivity.this, "Insufficient balance! Available ₹" + currentBal, Toast.LENGTH_LONG).show();
                return;
            }

            // Lock UI and show progress
            btnConfirm.setEnabled(false);
            btnCancel.setEnabled(false);
            layoutTransferProgress.setVisibility(View.VISIBLE);
            tvTransferStatus.setText("Signing offline token with Keystore RSA-2048...");

            // Execute offline cryptographic payment flow with Biometric authorization
            final double finalAmount = amount;
            executeCryptographicPayment(
                    finalMerchantId,
                    finalMerchantName,
                    finalMerchantIp,
                    finalMerchantPort,
                    finalAmount,
                    tvTransferStatus,
                    btnConfirm,
                    btnCancel
            );
        });

        mCurrentPaymentDialog.show();
    }

    private void executeCryptographicPayment(
            String merchantId,
            String merchantName,
            String merchantIp,
            int merchantPort,
            double amount,
            TextView tvTransferStatus,
            MaterialButton btnConfirm,
            MaterialButton btnCancel
    ) {
        // Step 1: Pre-check balance before biometric prompt
        double currentBal = mWalletManager.getBalance();
        if (amount > currentBal) {
            tvTransferStatus.setText("Insufficient vault balance.");
            btnConfirm.setEnabled(true);
            btnCancel.setEnabled(true);
            return;
        }

        // Step 2: Prepare Payload
        String publicKeyBase64 = KeystoreManager.getInstance().getPublicKeyBase64();
        if (publicKeyBase64 == null) {
            publicKeyBase64 = "KEYSTORE_FALLBACK_PUBLIC_KEY";
        }

        PaymentPayload payload = new PaymentPayload(
                merchantId,
                merchantName,
                mWalletManager.getCustomerId(),
                amount,
                publicKeyBase64
        );
        payload.setCustomerName(mWalletManager.getCustomerName());

        tvTransferStatus.setText("Awaiting Biometric Authorization...");

        // Step 3: Trigger Biometric Authorization + Keystore Offline Signature
        com.example.security.PaymentAuthManager.getInstance().authenticateAndSign(
                this,
                payload,
                new com.example.security.PaymentAuthManager.OnPaymentAuthListener() {
                    @Override
                    public void onAuthSuccess(PaymentPayload signedPayload) {
                        runOnUiThread(() -> {
                            // Deduct from local EncryptedSharedPreferences balance atomically
                            boolean deducted = mWalletManager.deductBalance(amount);
                            if (!deducted) {
                                tvTransferStatus.setText("Double-spend check failed: Insufficient balance.");
                                btnConfirm.setEnabled(true);
                                btnCancel.setEnabled(true);
                                return;
                            }

                            String jsonPayload = signedPayload.toJson();
                            Log.d(TAG, "Biometrically Signed Offline Token:\n" + jsonPayload);

                            // Save Customer-side ledger copy into Room Database as SYNC_PENDING
                            TransactionEntity entity = new TransactionEntity(
                                    signedPayload.getTransactionId(),
                                    signedPayload.getMerchantId(),
                                    signedPayload.getCustomerId(),
                                    signedPayload.getAmount(),
                                    signedPayload.getTimestamp(),
                                    signedPayload.getSignature(),
                                    signedPayload.getPublicKey(),
                                    TransactionEntity.STATUS_SYNC_PENDING,
                                    jsonPayload,
                                    System.currentTimeMillis(),
                                    null,
                                    signedPayload.getMerchantName(),
                                    signedPayload.getCustomerName(),
                                    0
                            );

                            AppDatabase.databaseWriteExecutor.execute(() -> {
                                AppDatabase.getInstance(getApplicationContext()).transactionDao().insert(entity);
                                SyncManager.enqueueImmediateSync(getApplicationContext());
                            });

                            tvTransferStatus.setText("Transmitting payment to Merchant terminal...");

                            final boolean[] isFinished = {false};

                            // Channel 1: High-Speed Direct Local P2P Transfer (Wi-Fi / Hotspot)
                            if (merchantIp != null && !merchantIp.isEmpty() && !"127.0.0.1".equals(merchantIp)) {
                                LocalP2pClient.sendPaymentTokenAsync(
                                        merchantIp,
                                        merchantPort > 0 ? merchantPort : 8899,
                                        jsonPayload,
                                        signedPayload.getTransactionId(),
                                        new LocalP2pClient.P2pTransferCallback() {
                                            @Override
                                            public void onSuccess(String transactionId) {
                                                runOnUiThread(() -> {
                                                    if (isFinished[0]) return;
                                                    isFinished[0] = true;
                                                    
                                                    // FIX: Update status to SUCCESS in DB
                                                    AppDatabase.databaseWriteExecutor.execute(() -> {
                                                        AppDatabase.getInstance(getApplicationContext())
                                                                .transactionDao()
                                                                .updateSyncStatus(transactionId, TransactionEntity.STATUS_SYNC_SUCCESS, System.currentTimeMillis());
                                                    });

                                                    tvTransferStatus.setText("Payment Beamed & Confirmed by Merchant Terminal!");
                                                    Toast.makeText(ScannerActivity.this, "Payment Delivered to Merchant: ₹" + amount, Toast.LENGTH_LONG).show();
                                                    new Handler(Looper.getMainLooper()).postDelayed(() -> {
                                                        if (mCurrentPaymentDialog != null) {
                                                            mCurrentPaymentDialog.dismiss();
                                                        }
                                                        finish();
                                                    }, 1000);
                                                });
                                            }

                                            @Override
                                            public void onFailure(String error) {
                                                Log.d(TAG, "Local P2P channel passed to BLE fallback: " + error);
                                            }
                                        }
                                );
                            }

                            // Channel 2: Bluetooth Low Energy (BLE P2P)
                            mBleManager.sendPaymentToken(
                                    merchantId,
                                    signedPayload.getTransactionId(),
                                    jsonPayload,
                                    new CallPayBleManager.BleTransferCallback() {
                                        @Override
                                        public void onTransferStarted() {
                                            runOnUiThread(() -> {
                                                if (!isFinished[0]) {
                                                    tvTransferStatus.setText("Scanning for Merchant POS BLE beacon...");
                                                }
                                            });
                                        }

                                        @Override
                                        public void onProgress(int percentage, String status) {
                                            runOnUiThread(() -> {
                                                if (!isFinished[0]) {
                                                    tvTransferStatus.setText(status);
                                                }
                                            });
                                        }

                                        @Override
                                        public void onTransferSuccess(String transactionId) {
                                            runOnUiThread(() -> {
                                                if (isFinished[0]) return;
                                                isFinished[0] = true;

                                                // FIX: Update status to SUCCESS in DB
                                                AppDatabase.databaseWriteExecutor.execute(() -> {
                                                    AppDatabase.getInstance(getApplicationContext())
                                                            .transactionDao()
                                                            .updateSyncStatus(transactionId, TransactionEntity.STATUS_SYNC_SUCCESS, System.currentTimeMillis());
                                                });

                                                tvTransferStatus.setText("Payment Beamed & Confirmed by Merchant Terminal!");
                                                Toast.makeText(ScannerActivity.this, "Offline Payment Complete: ₹" + amount, Toast.LENGTH_LONG).show();
                                                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                                                    if (mCurrentPaymentDialog != null) {
                                                        mCurrentPaymentDialog.dismiss();
                                                    }
                                                    finish();
                                                }, 1000);
                                            });
                                        }

                                        @Override
                                        public void onTransferFailed(String error) {
                                            runOnUiThread(() -> {
                                                if (isFinished[0]) return;
                                                isFinished[0] = true;
                                                tvTransferStatus.setText("Payment saved to Vault (" + error + ")");
                                                Toast.makeText(ScannerActivity.this, "Token saved to Offline Vault (" + signedPayload.getTransactionId() + ")", Toast.LENGTH_LONG).show();
                                                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                                                    if (mCurrentPaymentDialog != null) {
                                                        mCurrentPaymentDialog.dismiss();
                                                    }
                                                    finish();
                                                }, 1200);
                                            });
                                        }
                                    }
                            );
                        });
                    }

                    @Override
                    public void onAuthError(int errorCode, String errorMessage) {
                        runOnUiThread(() -> {
                            tvTransferStatus.setText("Auth cancelled: " + errorMessage);
                            btnConfirm.setEnabled(true);
                            btnCancel.setEnabled(true);
                        });
                    }

                    @Override
                    public void onAuthFailed() {
                        runOnUiThread(() -> {
                            tvTransferStatus.setText("Biometric verification failed. Please retry.");
                        });
                    }
                }
        );
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mCameraProvider != null) {
            try {
                mCameraProvider.unbindAll();
            } catch (Exception ignored) {}
        }
    }

    @Override
    protected void onDestroy() {
        if (mCameraProvider != null) {
            try {
                mCameraProvider.unbindAll();
            } catch (Exception ignored) {}
        }
        if (mCameraExecutor != null) {
            mCameraExecutor.shutdownNow();
        }
        super.onDestroy();
    }
}
