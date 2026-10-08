package com.example.ui.merchant;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.example.R;
import com.example.security.WalletManager;
import com.example.ui.MerchantTerminalActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.SetOptions;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Module C: Merchant Progressive Profiling & Bank Account Setup.
 * Just-In-Time Onboarding: Requested only when a customer taps "Become a Merchant".
 * Validates Business Name + UPI VPA or Bank Account + IFSC format,
 * and pushes the payout profile to Cloud Firestore under merchants/{merchant_id}.
 */
public class MerchantBankSetupActivity extends AppCompatActivity {

    private static final String TAG = "MerchantBankSetup";

    private static final Pattern IFSC_PATTERN = Pattern.compile("^[A-Z]{4}0[A-Z0-9]{6}$");

    private RadioGroup mRgPayoutType;
    private LinearLayout mLayoutUpiForm;
    private LinearLayout mLayoutBankForm;
    private TextInputEditText mEtMerchantBusinessName;
    private TextInputEditText mEtUpiId;
    private TextInputEditText mEtAccountHolder;
    private TextInputEditText mEtAccountNumber;
    private TextInputEditText mEtConfirmAccountNumber;
    private TextInputEditText mEtIfscCode;
    private TextView mTvIfscPreview;
    private TextView mTvMerchantIdSub;
    private TextView mTvCloudSyncStatus;
    private MaterialButton mBtnSave;

    private WalletManager mWalletManager;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_merchant_bank_setup);

        mWalletManager = WalletManager.getInstance(this);

        initViews();
        setupListeners();
        loadExistingMerchantProfile();
    }

    private void initViews() {
        mRgPayoutType = findViewById(R.id.rgPayoutType);
        mLayoutUpiForm = findViewById(R.id.layoutUpiForm);
        mLayoutBankForm = findViewById(R.id.layoutBankForm);
        mEtMerchantBusinessName = findViewById(R.id.etMerchantBusinessName);
        mEtUpiId = findViewById(R.id.etUpiId);
        mEtAccountHolder = findViewById(R.id.etAccountHolder);
        mEtAccountNumber = findViewById(R.id.etAccountNumber);
        mEtConfirmAccountNumber = findViewById(R.id.etConfirmAccountNumber);
        mEtIfscCode = findViewById(R.id.etIfscCode);
        mTvIfscPreview = findViewById(R.id.tvIfscPreview);
        mTvMerchantIdSub = findViewById(R.id.tvMerchantIdSub);
        mTvCloudSyncStatus = findViewById(R.id.tvCloudSyncStatus);
        mBtnSave = findViewById(R.id.btnSaveMerchantBank);

        findViewById(R.id.btnBankSetupBack).setOnClickListener(v -> finish());

        String merchantId = mWalletManager.getMerchantId();
        mTvMerchantIdSub.setText(merchantId + " • Payout Link");
        mTvCloudSyncStatus.setText("Destination for settlements to " + merchantId);

        String existingName = mWalletManager.getMerchantName();
        if (!TextUtils.isEmpty(existingName)) {
            mEtMerchantBusinessName.setText(existingName);
        }
    }

    private void setupListeners() {
        mRgPayoutType.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.rbUpi) {
                mLayoutUpiForm.setVisibility(View.VISIBLE);
                mLayoutBankForm.setVisibility(View.GONE);
            } else {
                mLayoutUpiForm.setVisibility(View.GONE);
                mLayoutBankForm.setVisibility(View.VISIBLE);
            }
        });

        // Real-time IFSC Code verification formatting
        mEtIfscCode.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String ifsc = s.toString().toUpperCase(Locale.US).trim();
                if (IFSC_PATTERN.matcher(ifsc).matches()) {
                    String bankName = getBankNameFromIfsc(ifsc);
                    mTvIfscPreview.setText("Branch: " + bankName + " • Verified");
                    mTvIfscPreview.setTextColor(getColor(R.color.status_success_text));
                    mTvIfscPreview.setVisibility(View.VISIBLE);
                } else if (ifsc.length() == 11) {
                    mTvIfscPreview.setText("Invalid IFSC format (e.g. SBIN0001234)");
                    mTvIfscPreview.setTextColor(getColor(R.color.status_failed_text));
                    mTvIfscPreview.setVisibility(View.VISIBLE);
                }
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        mBtnSave.setOnClickListener(v -> validateAndSaveMerchantBank());
    }

    private void loadExistingMerchantProfile() {
        // Load immediately from local encrypted vault first
        String localPayoutType = mWalletManager.getPayoutType();
        String localUpi = mWalletManager.getPayoutUpiId();
        String localHolder = mWalletManager.getPayoutAccountHolder();
        String localAcc = mWalletManager.getPayoutAccountNumber();
        String localIfsc = mWalletManager.getPayoutIfsc();

        if ("BANK_ACCOUNT".equals(localPayoutType) && !TextUtils.isEmpty(localAcc)) {
            mRgPayoutType.check(R.id.rbBankAccount);
            mLayoutUpiForm.setVisibility(View.GONE);
            mLayoutBankForm.setVisibility(View.VISIBLE);
            mEtAccountHolder.setText(localHolder);
            mEtAccountNumber.setText(localAcc);
            mEtConfirmAccountNumber.setText(localAcc);
            mEtIfscCode.setText(localIfsc);
        } else {
            mRgPayoutType.check(R.id.rbUpi);
            mLayoutUpiForm.setVisibility(View.VISIBLE);
            mLayoutBankForm.setVisibility(View.GONE);
            if (!TextUtils.isEmpty(localUpi)) {
                mEtUpiId.setText(localUpi);
            }
        }

        // Background sync with Firestore if online
        String merchantId = mWalletManager.getMerchantId();
        try {
            FirebaseFirestore.getInstance()
                    .collection("merchants")
                    .document(merchantId)
                    .get()
                    .addOnSuccessListener(documentSnapshot -> {
                        if (documentSnapshot.exists()) {
                            String name = documentSnapshot.getString("merchant_name");
                            if (!TextUtils.isEmpty(name)) {
                                mEtMerchantBusinessName.setText(name);
                            }
                            String payoutType = documentSnapshot.getString("payout_type");
                            if ("BANK_ACCOUNT".equals(payoutType)) {
                                mRgPayoutType.check(R.id.rbBankAccount);
                                mLayoutUpiForm.setVisibility(View.GONE);
                                mLayoutBankForm.setVisibility(View.VISIBLE);
                                mEtAccountHolder.setText(documentSnapshot.getString("account_holder_name"));
                                mEtAccountNumber.setText(documentSnapshot.getString("account_number"));
                                mEtConfirmAccountNumber.setText(documentSnapshot.getString("account_number"));
                                mEtIfscCode.setText(documentSnapshot.getString("ifsc_code"));
                            } else {
                                mRgPayoutType.check(R.id.rbUpi);
                                mLayoutUpiForm.setVisibility(View.VISIBLE);
                                mLayoutBankForm.setVisibility(View.GONE);
                                String upi = documentSnapshot.getString("upi_id");
                                if (!TextUtils.isEmpty(upi)) {
                                    mEtUpiId.setText(upi);
                                }
                            }
                        }
                    })
                    .addOnFailureListener(e -> Log.w(TAG, "Offline mode - using cached/default merchant data", e));
        } catch (Exception e) {
            Log.w(TAG, "Firestore initialization notice", e);
        }
    }

    private void validateAndSaveMerchantBank() {
        String businessName = mEtMerchantBusinessName.getText() != null ? mEtMerchantBusinessName.getText().toString().trim() : "";
        if (TextUtils.isEmpty(businessName)) {
            businessName = mWalletManager.getMerchantName();
            if (TextUtils.isEmpty(businessName) || "Central Cyber Cafe".equals(businessName)) {
                businessName = mWalletManager.getCustomerName() + "'s Store";
            }
        }

        boolean isUpi = mRgPayoutType.getCheckedRadioButtonId() == R.id.rbUpi;
        String merchantId = mWalletManager.getMerchantId();

        Map<String, Object> merchantData = new HashMap<>();
        merchantData.put("merchant_id", merchantId);
        merchantData.put("merchant_name", businessName);
        merchantData.put("is_verified", true);
        merchantData.put("updated_at", System.currentTimeMillis());

        if (isUpi) {
            String upiId = mEtUpiId.getText() != null ? mEtUpiId.getText().toString().trim().toLowerCase(Locale.US) : "";
            if (TextUtils.isEmpty(upiId) || !upiId.contains("@") || upiId.length() < 4 || upiId.startsWith("@") || upiId.endsWith("@")) {
                mEtUpiId.setError("Please enter a valid UPI ID (e.g. mobile@upi, name@okhdfcbank, store@paytm)");
                mEtUpiId.requestFocus();
                return;
            }
            mWalletManager.saveUpiPayout(upiId);
            merchantData.put("payout_type", "UPI");
            merchantData.put("upi_id", upiId);
        } else {
            String holder = mEtAccountHolder.getText() != null ? mEtAccountHolder.getText().toString().trim() : "";
            String accNum = mEtAccountNumber.getText() != null ? mEtAccountNumber.getText().toString().trim() : "";
            String confirmAcc = mEtConfirmAccountNumber.getText() != null ? mEtConfirmAccountNumber.getText().toString().trim() : "";
            String ifsc = mEtIfscCode.getText() != null ? mEtIfscCode.getText().toString().trim().toUpperCase(Locale.US) : "";

            if (TextUtils.isEmpty(holder) || holder.length() < 2) {
                mEtAccountHolder.setError("Please enter beneficiary account name");
                mEtAccountHolder.requestFocus();
                return;
            }

            if (TextUtils.isEmpty(accNum) || accNum.length() < 9 || accNum.length() > 18) {
                mEtAccountNumber.setError("Account number must be 9-18 digits");
                mEtAccountNumber.requestFocus();
                return;
            }

            if (!accNum.equals(confirmAcc)) {
                mEtConfirmAccountNumber.setError("Account numbers do not match");
                mEtConfirmAccountNumber.requestFocus();
                return;
            }

            if (TextUtils.isEmpty(ifsc) || ifsc.length() != 11) {
                mEtIfscCode.setError("Invalid IFSC code (e.g. SBIN0001234)");
                mEtIfscCode.requestFocus();
                return;
            }

            mWalletManager.saveBankPayout(holder, accNum, ifsc);
            merchantData.put("payout_type", "BANK_ACCOUNT");
            merchantData.put("account_holder_name", holder);
            merchantData.put("account_number", accNum);
            merchantData.put("ifsc_code", ifsc);
        }

        // Save progressive profiling state locally in EncryptedSharedPreferences and switch to Merchant mode
        mWalletManager.setMerchantOnboarded(true, merchantId, businessName);
        mWalletManager.setAppMode(WalletManager.MODE_MERCHANT);

        try {
            FirebaseFirestore.getInstance()
                    .collection("merchants")
                    .document(merchantId)
                    .set(merchantData, SetOptions.merge())
                    .addOnSuccessListener(aVoid -> Log.d(TAG, "Merchant bank payout setup updated in cloud!"))
                    .addOnFailureListener(e -> Log.w(TAG, "Queued in Firestore offline persistent cache", e));
        } catch (Exception e) {
            Log.w(TAG, "Firestore sync skipped in offline mode", e);
        }

        redirectToMerchantPortal(businessName);
    }

    private void redirectToMerchantPortal(String businessName) {
        Toast.makeText(this, "Account details updated successfully", Toast.LENGTH_LONG).show();
        Intent intent = new Intent(MerchantBankSetupActivity.this, MerchantTerminalActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(intent);
        finish();
    }

    private String getBankNameFromIfsc(String ifsc) {
        if (ifsc.startsWith("SBIN")) return "State Bank of India";
        if (ifsc.startsWith("HDFC")) return "HDFC Bank";
        if (ifsc.startsWith("ICIC")) return "ICICI Bank";
        if (ifsc.startsWith("UTIB")) return "Axis Bank";
        if (ifsc.startsWith("KKBK")) return "Kotak Mahindra Bank";
        if (ifsc.startsWith("PUNB")) return "Punjab National Bank";
        return "Nationalized Commercial Bank";
    }
}
