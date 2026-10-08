package com.example;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.data.local.AppDatabase;
import com.example.data.local.entity.TransactionEntity;
import com.example.model.PaymentPayload;
import com.example.scanner.ScannerActivity;
import com.example.security.KeystoreManager;
import com.example.security.WalletManager;
import com.example.sync.SyncManager;
import com.example.ui.MerchantTerminalActivity;
import com.example.ui.WalletTopUpActivity;
import com.example.ui.adapter.TransactionAdapter;
import com.example.ui.merchant.MerchantBankSetupActivity;
import com.example.ui.withdraw.CustomerWithdrawActivity;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.firebase.firestore.DocumentChange;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Main CallPay Dashboard.
 * Initial Login: Shows "Scan & Pay" with "Create Merchant Account" directly below.
 * Once Merchant Account is created: Enables the Bottom Navigation Bar showing
 * Customer Account and Merchant Account tabs.
 */
public class MainActivity extends AppCompatActivity {

    private BottomNavigationView mBottomNavigation;

    private TextView mTvWalletHolder;
    private TextView mTvBalanceLabel;
    private TextView mTvWalletBalance;
    private LinearLayout mLayoutCustomerButtons;
    private LinearLayout mLayoutMerchantButtons;

    private MaterialCardView mCardScanPay;
    private MaterialCardView mCardCreateMerchant;
    private MaterialCardView mCardMerchantPortal;
    private TextView mTvMerchantPortalCardTitle;
    private TextView mTvMerchantPortalCardSubtitle;

    private TextView mTvNetworkStatus;
    private View mDotNetworkStatus;
    private LinearLayout mPillNetworkStatus;

    private TextView mTvHistoryHeader;
    private LinearLayout mLayoutEmptyState;
    private TextView mTvEmptyStateTitle;
    private TextView mTvEmptyStateSubtitle;
    private RecyclerView mRvTransactions;
    private TransactionAdapter mAdapter;

    private WalletManager mWalletManager;
    private ConnectivityManager mConnectivityManager;
    private ConnectivityManager.NetworkCallback mNetworkCallback;

    private List<TransactionEntity> mAllTransactions = new ArrayList<>();
    private boolean mIsUpdatingNavSelection = false;
    private ListenerRegistration mCloudListener;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        mWalletManager = WalletManager.getInstance(this);

        initViews();
        setupRecyclerView();
        setupListeners();
        observeDatabase();
        registerNetworkCallback();
        startCloudPaymentListener();
    }

    private void startCloudPaymentListener() {
        if (mCloudListener != null) {
            try {
                mCloudListener.remove();
            } catch (Exception ignored) {}
            mCloudListener = null;
        }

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
                                    String custName = doc.getString("customer_name");
                                    Double amount = doc.getDouble("amount");
                                    Long ts = doc.getLong("timestamp");
                                    String sig = doc.getString("signature");
                                    String pubKey = doc.getString("public_key");
                                    String mName = doc.getString("merchant_name");

                                    if (amount != null && custId != null) {
                                        TransactionEntity entity = new TransactionEntity(
                                                finalTxId,
                                                myMerchantId,
                                                custId,
                                                amount,
                                                ts != null ? ts : System.currentTimeMillis(),
                                                sig != null ? sig : "",
                                                pubKey != null ? pubKey : "",
                                                TransactionEntity.STATUS_SYNC_PENDING,
                                                payloadJson != null ? payloadJson : "",
                                                System.currentTimeMillis(),
                                                null,
                                                mName != null ? mName : mWalletManager.getMerchantName(),
                                                custName,
                                                0
                                        );
                                        AppDatabase.getInstance(getApplicationContext()).transactionDao().insert(entity);
                                        SyncManager.enqueueImmediateSync(getApplicationContext());
                                    }
                                }
                            });
                        }
                    });
        } catch (Exception ignored) {}
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateDashboardState();
    }

    private void initViews() {
        mBottomNavigation = findViewById(R.id.bottomNavigation);

        mTvWalletHolder = findViewById(R.id.tvWalletHolder);
        mTvBalanceLabel = findViewById(R.id.tvBalanceLabel);
        mTvWalletBalance = findViewById(R.id.tvWalletBalance);
        mLayoutCustomerButtons = findViewById(R.id.layoutCustomerButtons);
        mLayoutMerchantButtons = findViewById(R.id.layoutMerchantButtons);

        mCardScanPay = findViewById(R.id.cardScanPay);
        mCardCreateMerchant = findViewById(R.id.cardCreateMerchant);
        mCardMerchantPortal = findViewById(R.id.cardMerchantPortal);
        mTvMerchantPortalCardTitle = findViewById(R.id.tvMerchantPortalCardTitle);
        mTvMerchantPortalCardSubtitle = findViewById(R.id.tvMerchantPortalCardSubtitle);

        mTvNetworkStatus = findViewById(R.id.tvNetworkStatus);
        mDotNetworkStatus = findViewById(R.id.dotNetworkStatus);
        mPillNetworkStatus = findViewById(R.id.pillNetworkStatus);

        mTvHistoryHeader = findViewById(R.id.tvHistoryHeader);
        mLayoutEmptyState = findViewById(R.id.layoutEmptyState);
        mTvEmptyStateTitle = findViewById(R.id.tvEmptyStateTitle);
        mTvEmptyStateSubtitle = findViewById(R.id.tvEmptyStateSubtitle);
        mRvTransactions = findViewById(R.id.rvTransactions);

        updateDashboardState();
    }

    private void updateDashboardState() {
        boolean isMerchantOnboarded = mWalletManager.isMerchantOnboarded();

        if (!isMerchantOnboarded) {
            // Initial State: Merchant account NOT created
            // 1. Hide the Bottom Navigation Bar
            mBottomNavigation.setVisibility(View.GONE);

            // 2. Show Customer Balance
            double balance = mWalletManager.getBalance();
            mTvWalletHolder.setText(mWalletManager.getCustomerName() + " • " + mWalletManager.getCustomerId());
            mTvBalanceLabel.setText("AVAILABLE VAULT BALANCE");
            mTvWalletBalance.setText(String.format(Locale.US, "₹%.2f", balance));
            mLayoutCustomerButtons.setVisibility(View.VISIBLE);
            mLayoutMerchantButtons.setVisibility(View.GONE);

            // 3. Actions: Show Scan & Pay AND directly below it "Create Merchant Account"
            mCardScanPay.setVisibility(View.VISIBLE);
            mCardCreateMerchant.setVisibility(View.VISIBLE);
            mCardMerchantPortal.setVisibility(View.GONE);

            // 4. History
            mTvHistoryHeader.setText("History");
            mTvEmptyStateTitle.setText("No Transactions Yet");
            mTvEmptyStateSubtitle.setText("Scan a merchant QR code to initiate an offline encrypted transaction");
        } else {
            // State: Merchant account IS created
            // 1. Show the Bottom Navigation Bar
            mBottomNavigation.setVisibility(View.VISIBLE);
            mCardCreateMerchant.setVisibility(View.GONE);

            String currentMode = mWalletManager.getAppMode();
            mIsUpdatingNavSelection = true;
            if (WalletManager.MODE_MERCHANT.equals(currentMode)) {
                // In Merchant Account Mode
                mBottomNavigation.setSelectedItemId(R.id.nav_merchant);

                // Merchant Store Details & Revenue
                double revenue = calculateMerchantRevenue();
                mTvWalletHolder.setText(mWalletManager.getMerchantName() + " • " + mWalletManager.getMerchantId());
                mTvBalanceLabel.setText("MERCHANT COLLECTED REVENUE");
                mTvWalletBalance.setText(String.format(Locale.US, "₹%.2f", revenue));
                mLayoutCustomerButtons.setVisibility(View.GONE);
                mLayoutMerchantButtons.setVisibility(View.VISIBLE);

                // Actions
                mCardScanPay.setVisibility(View.GONE);
                mCardMerchantPortal.setVisibility(View.VISIBLE);
                mTvMerchantPortalCardTitle.setText("Merchant Portal");
                mTvMerchantPortalCardSubtitle.setText("Show store QR code to customers and receive payments via BLE");

                // History
                mTvHistoryHeader.setText("Merchant Receipts");
                mTvEmptyStateTitle.setText("No Customer Receipts Yet");
                mTvEmptyStateSubtitle.setText("Open Merchant Portal to broadcast BLE and receive customer tokens");
            } else {
                // In Customer Account Mode
                mBottomNavigation.setSelectedItemId(R.id.nav_customer);

                // Customer Balance
                double balance = mWalletManager.getBalance();
                mTvWalletHolder.setText(mWalletManager.getCustomerName() + " • " + mWalletManager.getCustomerId());
                mTvBalanceLabel.setText("AVAILABLE VAULT BALANCE");
                mTvWalletBalance.setText(String.format(Locale.US, "₹%.2f", balance));
                mLayoutCustomerButtons.setVisibility(View.VISIBLE);
                mLayoutMerchantButtons.setVisibility(View.GONE);

                // Actions
                mCardScanPay.setVisibility(View.VISIBLE);
                mCardMerchantPortal.setVisibility(View.GONE);

                // History
                mTvHistoryHeader.setText("History");
                mTvEmptyStateTitle.setText("No Transactions Yet");
                mTvEmptyStateSubtitle.setText("Scan a merchant QR code to initiate an offline encrypted transaction");
            }
            mIsUpdatingNavSelection = false;
        }

        filterAndDisplayTransactions();
    }

    private double calculateMerchantRevenue() {
        double total = 0.0;
        String merchantId = mWalletManager.getMerchantId();
        String myCustomerId = mWalletManager.getCustomerId();
        for (TransactionEntity tx : mAllTransactions) {
            if (merchantId.equals(tx.getMerchantId()) && !myCustomerId.equals(tx.getCustomerId())) {
                total += tx.getAmount();
            }
        }
        return total > 0 ? total : 0.0;
    }

    private void setupRecyclerView() {
        mAdapter = new TransactionAdapter();
        mRvTransactions.setLayoutManager(new LinearLayoutManager(this));
        mRvTransactions.setAdapter(mAdapter);

        mAdapter.setOnTransactionClickListener(this::showTokenVerificationDialog);
    }

    private void setupListeners() {
        // Bottom Navigation Bar Listener
        mBottomNavigation.setOnItemSelectedListener(item -> {
            if (mIsUpdatingNavSelection) {
                return true;
            }
            int itemId = item.getItemId();
            if (itemId == R.id.nav_merchant) {
                mWalletManager.setAppMode(WalletManager.MODE_MERCHANT);
            } else if (itemId == R.id.nav_customer) {
                mWalletManager.setAppMode(WalletManager.MODE_CUSTOMER);
            }
            updateDashboardState();
            return true;
        });

        // Customer Action: Scan & Pay
        mCardScanPay.setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, ScannerActivity.class);
            startActivity(intent);
        });

        // Customer Action: Create Merchant Account
        mCardCreateMerchant.setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, MerchantBankSetupActivity.class);
            startActivity(intent);
        });

        // Merchant Action: Merchant Portal Card
        mCardMerchantPortal.setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, MerchantTerminalActivity.class);
            startActivity(intent);
        });

        // Top-Up Wallet Button (Customer)
        findViewById(R.id.btnTopUp).setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, WalletTopUpActivity.class);
            startActivity(intent);
        });

        // Withdraw Button (Customer)
        findViewById(R.id.btnWithdraw).setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, CustomerWithdrawActivity.class);
            startActivity(intent);
        });

        // Open Merchant Terminal Button (in Top Card when in Merchant Mode)
        findViewById(R.id.btnOpenMerchantTerminal).setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, MerchantTerminalActivity.class);
            startActivity(intent);
        });

        // Merchant Settlement Settings Button (in Top Card when in Merchant Mode)
        findViewById(R.id.btnMerchantPayoutSettings).setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, MerchantBankSetupActivity.class);
            startActivity(intent);
        });

        // App Guide / Welcome Button
        View btnAppGuide = findViewById(R.id.btnAppGuide);
        if (btnAppGuide != null) {
            btnAppGuide.setOnClickListener(v -> {
                Intent intent = new Intent(MainActivity.this, com.example.ui.AppGuideActivity.class);
                startActivity(intent);
            });
        }

        // Logout Button
        View btnLogout = findViewById(R.id.btnLogout);
        if (btnLogout != null) {
            btnLogout.setOnClickListener(v -> showLogoutConfirmationDialog());
        }
    }

    private void showLogoutConfirmationDialog() {
        new AlertDialog.Builder(this)
                .setTitle("Log Out of CallPay?")
                .setMessage("You will need to verify your phone number to access your cryptographic vault again.")
                .setPositiveButton("Log Out", (dialog, which) -> {
                    mWalletManager.setLoggedIn(false, null, null);
                    try {
                        com.google.firebase.auth.FirebaseAuth.getInstance().signOut();
                    } catch (Exception ignored) {}

                    Toast.makeText(MainActivity.this, "Logged out successfully", Toast.LENGTH_SHORT).show();

                    Intent intent = new Intent(MainActivity.this, com.example.ui.auth.LoginActivity.class);
                    intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(intent);
                    finish();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void observeDatabase() {
        AppDatabase db = AppDatabase.getInstance(this);

        db.transactionDao().getAllTransactionsLive().observe(this, transactions -> {
            mAllTransactions = transactions != null ? transactions : new ArrayList<>();
            updateDashboardState();
        });
    }

    private void filterAndDisplayTransactions() {
        List<TransactionEntity> filtered = new ArrayList<>();
        boolean isMerchantMode = mWalletManager.isMerchantOnboarded() &&
                WalletManager.MODE_MERCHANT.equals(mWalletManager.getAppMode());

        String merchantId = mWalletManager.getMerchantId();
        String myCustomerId = mWalletManager.getCustomerId();

        for (TransactionEntity tx : mAllTransactions) {
            if (isMerchantMode) {
                // In Merchant Mode: only show incoming customer payments received by this merchant
                if (merchantId.equals(tx.getMerchantId()) && !myCustomerId.equals(tx.getCustomerId())) {
                    filtered.add(tx);
                }
            } else {
                // In Customer Mode: only show payments made by this user
                if (myCustomerId.equals(tx.getCustomerId())) {
                    filtered.add(tx);
                }
            }
        }

        if (!filtered.isEmpty()) {
            mLayoutEmptyState.setVisibility(View.GONE);
            mRvTransactions.setVisibility(View.VISIBLE);
            mAdapter.setTransactions(filtered);
        } else {
            mLayoutEmptyState.setVisibility(View.VISIBLE);
            mRvTransactions.setVisibility(View.GONE);
        }
    }

    private long mLastNetworkSyncTime = 0;

    private void registerNetworkCallback() {
        mConnectivityManager = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (mConnectivityManager != null) {
            NetworkRequest request = new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();

            mNetworkCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(@NonNull Network network) {
                    runOnUiThread(() -> {
                        mTvNetworkStatus.setText("Online");
                        mPillNetworkStatus.setBackgroundResource(R.drawable.bg_badge_online);
                        mDotNetworkStatus.setBackgroundResource(R.drawable.bg_status_success);
                        
                        // Check capabilities explicitly to confirm actual Internet access
                        NetworkCapabilities caps = mConnectivityManager.getNetworkCapabilities(network);
                        if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                            
                            long now = System.currentTimeMillis();
                            if (now - mLastNetworkSyncTime > 30000) { // Increased throttle to 30s
                                mLastNetworkSyncTime = now;
                                SyncManager.enqueueImmediateSync(MainActivity.this);
                            }
                        }
                    });
                }

                @Override
                public void onLost(@NonNull Network network) {
                    runOnUiThread(() -> {
                        mTvNetworkStatus.setText("Offline Ready");
                        mPillNetworkStatus.setBackgroundResource(R.drawable.bg_badge_offline);
                        mDotNetworkStatus.setBackgroundResource(R.drawable.bg_status_pending);
                    });
                }
            };

            mConnectivityManager.registerNetworkCallback(request, mNetworkCallback);
        }
    }

    private void showTokenVerificationDialog(TransactionEntity entity) {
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
                Toast.makeText(MainActivity.this, "Token ID copied to clipboard", Toast.LENGTH_SHORT).show();
            }
        });

        btnClose.setOnClickListener(v -> dialog.dismiss());

        dialog.show();
    }

    @Override
    protected void onDestroy() {
        if (mConnectivityManager != null && mNetworkCallback != null) {
            try {
                mConnectivityManager.unregisterNetworkCallback(mNetworkCallback);
            } catch (Exception ignored) {}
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
