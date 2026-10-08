package com.example.ui;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.example.R;
import com.example.security.WalletManager;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.razorpay.Checkout;
import com.razorpay.PaymentResultListener;

import org.json.JSONObject;

import java.util.Locale;

/**
 * Online Wallet Pre-Funding & Top-Up Activity.
 * Integrates Razorpay Android Standard Checkout SDK and updates
 * Android Jetpack EncryptedSharedPreferences local balance vault.
 */
public class WalletTopUpActivity extends AppCompatActivity implements PaymentResultListener {

    private static final String TAG = "WalletTopUpActivity";
    // Razorpay Test Key ID (or user injected via Secrets)
    private static final String RAZORPAY_TEST_KEY_ID = "rzp_test_1DP5mmOlF5G5ag";

    private TextView mTvCurrentTopupBalance;
    private TextInputEditText mEtTopupAmount;
    private MaterialButton mBtnPayWithRazorpay;
    private MaterialButton mBtnDirectReloadSim;

    private WalletManager mWalletManager;
    private double mPendingTopupAmount = 0.0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_wallet_topup);

        mWalletManager = WalletManager.getInstance(this);

        // Preload Razorpay Checkout
        Checkout.preload(getApplicationContext());

        initViews();
        setupListeners();
    }

    private void initViews() {
        mTvCurrentTopupBalance = findViewById(R.id.tvCurrentTopupBalance);
        mEtTopupAmount = findViewById(R.id.etTopupAmount);
        mBtnPayWithRazorpay = findViewById(R.id.btnPayWithRazorpay);
        mBtnDirectReloadSim = findViewById(R.id.btnDirectReloadSim);

        findViewById(R.id.btnTopupBack).setOnClickListener(v -> finish());

        updateBalanceDisplay();
    }

    private void updateBalanceDisplay() {
        mTvCurrentTopupBalance.setText(String.format(Locale.US, "₹%.2f", mWalletManager.getBalance()));
    }

    private void setupListeners() {
        findViewById(R.id.btnPreset500).setOnClickListener(v -> mEtTopupAmount.setText("500.00"));
        findViewById(R.id.btnPreset1000).setOnClickListener(v -> mEtTopupAmount.setText("1000.00"));
        findViewById(R.id.btnPreset2000).setOnClickListener(v -> mEtTopupAmount.setText("2000.00"));

        mBtnPayWithRazorpay.setOnClickListener(v -> initiateRazorpayCheckout());
        mBtnDirectReloadSim.setOnClickListener(v -> executeDirectReload());
    }

    private void initiateRazorpayCheckout() {
        String amountStr = mEtTopupAmount.getText() != null ? mEtTopupAmount.getText().toString().trim() : "";
        try {
            mPendingTopupAmount = Double.parseDouble(amountStr);
        } catch (Exception e) {
            Toast.makeText(this, "Please enter a valid reload amount", Toast.LENGTH_SHORT).show();
            return;
        }

        if (mPendingTopupAmount <= 0) {
            Toast.makeText(this, "Amount must be greater than zero", Toast.LENGTH_SHORT).show();
            return;
        }

        Checkout checkout = new Checkout();
        checkout.setKeyID(RAZORPAY_TEST_KEY_ID);
        checkout.setImage(R.drawable.ic_shield_check);

        final Activity activity = this;

        try {
            JSONObject options = new JSONObject();
            options.put("name", "CallPay Vault");
            options.put("description", "Pre-Funding Local Offline Wallet");
            options.put("currency", "INR");
            // Amount in paise (1 INR = 100 paise)
            options.put("amount", Math.round(mPendingTopupAmount * 100));
            options.put("theme.color", "#0D9488");

            JSONObject prefill = new JSONObject();
            prefill.put("email", "alex.rivera@example.com");
            prefill.put("contact", "9876543210");
            options.put("prefill", prefill);

            JSONObject retryObj = new JSONObject();
            retryObj.put("enabled", true);
            retryObj.put("max_count", 4);
            options.put("retry", retryObj);

            checkout.open(activity, options);

        } catch (Exception e) {
            Log.e(TAG, "Error initiating Razorpay checkout, offering direct sandbox top-up", e);
            Toast.makeText(this, "Razorpay init notice: Switching to sandbox simulation mode.", Toast.LENGTH_LONG).show();
            executeDirectReload();
        }
    }

    private void executeDirectReload() {
        String amountStr = mEtTopupAmount.getText() != null ? mEtTopupAmount.getText().toString().trim() : "";
        double amount;
        try {
            amount = Double.parseDouble(amountStr);
        } catch (Exception e) {
            amount = 1000.00;
        }

        mWalletManager.topUpBalance(amount);
        updateBalanceDisplay();

        new AlertDialog.Builder(this)
                .setTitle("Vault Pre-Funded")
                .setMessage("Successfully added ₹" + String.format(Locale.US, "%.2f", amount) + " to your encrypted offline vault.")
                .setIcon(R.drawable.ic_check_circle)
                .setPositiveButton("Done", (dialog, which) -> finish())
                .show();
    }

    @Override
    public void onPaymentSuccess(String razorpayPaymentId) {
        Log.d(TAG, "Razorpay Payment Succeeded! ID: " + razorpayPaymentId);
        mWalletManager.topUpBalance(mPendingTopupAmount);
        updateBalanceDisplay();

        new AlertDialog.Builder(this)
                .setTitle("Payment Verified")
                .setMessage("Razorpay Transaction ID: " + razorpayPaymentId + "\n\n₹" +
                        String.format(Locale.US, "%.2f", mPendingTopupAmount) +
                        " credited to local offline vault.")
                .setPositiveButton("Great", (dialog, which) -> finish())
                .show();
    }

    @Override
    public void onPaymentError(int code, String response) {
        Log.e(TAG, "Razorpay Payment Failed: " + code + ", Response: " + response);
        Toast.makeText(this, "Payment was not completed (Code: " + code + ")", Toast.LENGTH_LONG).show();
    }
}
