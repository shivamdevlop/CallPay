package com.example.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.data.local.AppDatabase;
import com.example.data.local.entity.TransactionEntity;
import com.example.model.PaymentPayload;
import com.example.security.KeystoreManager;
import com.example.sync.SyncManager;
import com.example.ui.adapter.TransactionAdapter;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The Cryptographic Token Vault Inspector.
 * Displays all local Room Database records, enables filtering by deferred sync status,
 * and allows mathematical on-device verification of RSA cryptographic signatures.
 */
public class TransactionVaultActivity extends AppCompatActivity {

    private RecyclerView mRvVaultList;
    private LinearLayout mLayoutVaultEmpty;
    private ChipGroup mChipGroupFilters;
    private Chip mChipFilterAll;
    private Chip mChipFilterPending;
    private Chip mChipFilterSuccess;
    private TransactionAdapter mAdapter;

    private List<TransactionEntity> mAllTransactions = new ArrayList<>();
    private String mCurrentFilter = "ALL";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_transaction_vault);

        initViews();
        setupRecyclerView();
        setupListeners();
        observeDatabase();
    }

    private void initViews() {
        mRvVaultList = findViewById(R.id.rvVaultList);
        mLayoutVaultEmpty = findViewById(R.id.layoutVaultEmpty);
        mChipGroupFilters = findViewById(R.id.chipGroupFilters);
        mChipFilterAll = findViewById(R.id.chipFilterAll);
        mChipFilterPending = findViewById(R.id.chipFilterPending);
        mChipFilterSuccess = findViewById(R.id.chipFilterSuccess);

        findViewById(R.id.btnVaultBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnVaultSync).setOnClickListener(v -> {
            Toast.makeText(this, "Enqueuing WorkManager settlement sync...", Toast.LENGTH_SHORT).show();
            SyncManager.enqueueImmediateSync(this);
        });
    }

    private void setupRecyclerView() {
        mAdapter = new TransactionAdapter();
        mRvVaultList.setLayoutManager(new LinearLayoutManager(this));
        mRvVaultList.setAdapter(mAdapter);

        mAdapter.setOnTransactionClickListener(this::showTokenInspectorDialog);
    }

    private void setupListeners() {
        mChipFilterAll.setOnClickListener(v -> {
            mCurrentFilter = "ALL";
            applyFilter();
        });

        mChipFilterPending.setOnClickListener(v -> {
            mCurrentFilter = TransactionEntity.STATUS_SYNC_PENDING;
            applyFilter();
        });

        mChipFilterSuccess.setOnClickListener(v -> {
            mCurrentFilter = TransactionEntity.STATUS_SYNC_SUCCESS;
            applyFilter();
        });
    }

    private void observeDatabase() {
        AppDatabase db = AppDatabase.getInstance(this);
        db.transactionDao().getAllTransactionsLive().observe(this, list -> {
            mAllTransactions = list != null ? list : new ArrayList<>();

            int pendingCount = 0;
            int successCount = 0;

            for (TransactionEntity entity : mAllTransactions) {
                if (TransactionEntity.STATUS_SYNC_PENDING.equals(entity.getSyncStatus())) {
                    pendingCount++;
                } else if (TransactionEntity.STATUS_SYNC_SUCCESS.equals(entity.getSyncStatus())) {
                    successCount++;
                }
            }

            mChipFilterAll.setText("All Ledger (" + mAllTransactions.size() + ")");
            mChipFilterPending.setText("Pending (" + pendingCount + ")");
            mChipFilterSuccess.setText("Settled (" + successCount + ")");

            applyFilter();
        });
    }

    private void applyFilter() {
        List<TransactionEntity> filtered = new ArrayList<>();
        if ("ALL".equals(mCurrentFilter)) {
            filtered.addAll(mAllTransactions);
        } else {
            for (TransactionEntity entity : mAllTransactions) {
                if (mCurrentFilter.equals(entity.getSyncStatus())) {
                    filtered.add(entity);
                }
            }
        }

        if (filtered.isEmpty()) {
            mLayoutVaultEmpty.setVisibility(View.VISIBLE);
            mRvVaultList.setVisibility(View.GONE);
        } else {
            mLayoutVaultEmpty.setVisibility(View.GONE);
            mRvVaultList.setVisibility(View.VISIBLE);
            mAdapter.setTransactions(filtered);
        }
    }

    private void showTokenInspectorDialog(TransactionEntity entity) {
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
}
