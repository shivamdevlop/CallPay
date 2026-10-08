package com.example.security;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import java.util.UUID;

/**
 * Production-ready Local Wallet Vault using Android Jetpack Security (EncryptedSharedPreferences).
 * Securely stores customer ID, pre-funded wallet balance, and prevents local double-spending
 * using atomic synchronization and balance checks.
 */
public class WalletManager {

    private static final String TAG = "WalletManager";
    private static final String ENCRYPTED_PREFS_FILE = "callpay_secure_vault_prefs";
    private static final String KEY_WALLET_BALANCE = "vault_balance";
    private static final String KEY_CUSTOMER_ID = "vault_customer_id";
    private static final String KEY_CUSTOMER_NAME = "vault_customer_name";
    private static final String KEY_MERCHANT_ID = "vault_merchant_id";
    private static final String KEY_MERCHANT_NAME = "vault_merchant_name";
    private static final String KEY_APP_MODE = "vault_app_mode"; // "CUSTOMER" or "MERCHANT"
    private static final String KEY_IS_LOGGED_IN = "vault_is_logged_in";
    private static final String KEY_USER_PHONE = "vault_user_phone";
    private static final String KEY_USER_UID = "vault_user_uid";
    private static final String KEY_IS_MERCHANT_ONBOARDED = "vault_is_merchant_onboarded";
    private static final String KEY_PAYOUT_TYPE = "vault_payout_type";
    private static final String KEY_PAYOUT_UPI_ID = "vault_payout_upi_id";
    private static final String KEY_PAYOUT_ACCOUNT_HOLDER = "vault_payout_account_holder";
    private static final String KEY_PAYOUT_ACCOUNT_NUMBER = "vault_payout_account_number";
    private static final String KEY_PAYOUT_IFSC = "vault_payout_ifsc";

    public static final String MODE_CUSTOMER = "CUSTOMER";
    public static final String MODE_MERCHANT = "MERCHANT";

    private static volatile WalletManager sInstance;
    private SharedPreferences mEncryptedPrefs;

    private WalletManager(Context context) {
        initEncryptedPrefs(context);
    }

    public static WalletManager getInstance(Context context) {
        if (sInstance == null) {
            synchronized (WalletManager.class) {
                if (sInstance == null) {
                    sInstance = new WalletManager(context.getApplicationContext());
                }
            }
        }
        return sInstance;
    }

    private void initEncryptedPrefs(Context context) {
        try {
            MasterKey masterKey = new MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build();

            mEncryptedPrefs = EncryptedSharedPreferences.create(
                    context,
                    ENCRYPTED_PREFS_FILE,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            );

            // Initialize default test customer ID and initial starter offline vault balance if empty
            if (!mEncryptedPrefs.contains(KEY_CUSTOMER_ID)) {
                String randomCust = "CUST_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
                String uniqueMerchantId = "MERCHANT_" + randomCust.replace("CUST_", "");
                mEncryptedPrefs.edit()
                        .putString(KEY_CUSTOMER_ID, randomCust)
                        .putString(KEY_CUSTOMER_NAME, "CallPay User")
                        .putString(KEY_MERCHANT_ID, uniqueMerchantId)
                        .putString(KEY_MERCHANT_NAME, "CallPay Store")
                        .putString(KEY_WALLET_BALANCE, "5000.00") // Initial ₹5,000 offline vault balance
                        .putString(KEY_APP_MODE, MODE_CUSTOMER)
                        .apply();
                Log.d(TAG, "Initialized new customer vault with ID: " + randomCust + " and Merchant ID: " + uniqueMerchantId);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error creating EncryptedSharedPreferences, falling back to standard private prefs", e);
            mEncryptedPrefs = context.getSharedPreferences(ENCRYPTED_PREFS_FILE + "_fallback", Context.MODE_PRIVATE);
        }
    }

    /**
     * Reads current available balance in the local offline vault.
     */
    public synchronized double getBalance() {
        if (mEncryptedPrefs == null) return 0.0;
        String val = mEncryptedPrefs.getString(KEY_WALLET_BALANCE, "0.00");
        try {
            return Double.parseDouble(val);
        } catch (Exception e) {
            return 0.0;
        }
    }

    /**
     * Atomically checks balance and deducts amount if sufficient funds exist.
     * Prevents local double-spending before generating cryptographic token.
     *
     * @param amount Amount to deduct.
     * @return true if deduction was successful, false if insufficient balance.
     */
    public synchronized boolean deductBalance(double amount) {
        if (amount <= 0) return false;
        double current = getBalance();
        if (current >= amount) {
            double newBalance = current - amount;
            mEncryptedPrefs.edit()
                    .putString(KEY_WALLET_BALANCE, String.format(java.util.Locale.US, "%.2f", newBalance))
                    .commit(); // Synchronous commit for strict atomic persistence
            Log.d(TAG, "Balance deducted: ₹" + amount + ", New Balance: ₹" + newBalance);
            return true;
        } else {
            Log.w(TAG, "Insufficient balance: Required ₹" + amount + ", Available ₹" + current);
            return false;
        }
    }

    /**
     * Tops up the wallet balance following a successful Razorpay or online reload.
     */
    public synchronized void topUpBalance(double amount) {
        if (amount <= 0) return;
        double current = getBalance();
        double newBalance = current + amount;
        mEncryptedPrefs.edit()
                .putString(KEY_WALLET_BALANCE, String.format(java.util.Locale.US, "%.2f", newBalance))
                .commit();
        Log.d(TAG, "Balance topped up: ₹" + amount + ", New Balance: ₹" + newBalance);
    }

    /**
     * Explicitly sets balance (used during sync reconciliation with Cloud Firestore).
     */
    public synchronized void setBalance(double newBalance) {
        mEncryptedPrefs.edit()
                .putString(KEY_WALLET_BALANCE, String.format(java.util.Locale.US, "%.2f", Math.max(0.0, newBalance)))
                .commit();
    }

    public synchronized String getCustomerId() {
        return mEncryptedPrefs.getString(KEY_CUSTOMER_ID, "CUST_DEFAULT");
    }

    public synchronized String getCustomerName() {
        return mEncryptedPrefs.getString(KEY_CUSTOMER_NAME, "CallPay Customer");
    }

    public synchronized String getMerchantId() {
        if (mEncryptedPrefs == null) return "MERCHANT_DEFAULT";
        String id = mEncryptedPrefs.getString(KEY_MERCHANT_ID, "");
        if (id == null || id.isEmpty() || "MERCHANT_CALLPAY_01".equals(id)) {
            String custId = getCustomerId();
            String uniqueId = "MERCHANT_" + custId.replace("CUST_", "");
            mEncryptedPrefs.edit().putString(KEY_MERCHANT_ID, uniqueId).apply();
            return uniqueId;
        }
        return id;
    }

    public synchronized String getMerchantName() {
        if (mEncryptedPrefs == null) return "My Store";
        String name = mEncryptedPrefs.getString(KEY_MERCHANT_NAME, "");
        if (name == null || name.isEmpty() || "Central Cyber Cafe".equals(name) || "CallPay Store".equals(name)) {
            String custName = getCustomerName();
            String storeName = (!custName.isEmpty() && !"CallPay User".equals(custName)) ? custName + "'s Store" : "CallPay Merchant";
            mEncryptedPrefs.edit().putString(KEY_MERCHANT_NAME, storeName).apply();
            return storeName;
        }
        return name;
    }

    public synchronized String getAppMode() {
        return mEncryptedPrefs.getString(KEY_APP_MODE, MODE_CUSTOMER);
    }

    public synchronized void setAppMode(String mode) {
        mEncryptedPrefs.edit().putString(KEY_APP_MODE, mode).apply();
    }

    public synchronized boolean isLoggedIn() {
        if (mEncryptedPrefs == null) return false;
        return mEncryptedPrefs.getBoolean(KEY_IS_LOGGED_IN, false);
    }

    public synchronized void setLoggedIn(boolean loggedIn, String phone, String uid) {
        if (mEncryptedPrefs == null) return;
        mEncryptedPrefs.edit()
                .putBoolean(KEY_IS_LOGGED_IN, loggedIn)
                .putString(KEY_USER_PHONE, phone != null ? phone : "")
                .putString(KEY_USER_UID, uid != null ? uid : "")
                .commit();
    }

    public synchronized void setLoggedIn(boolean loggedIn, String phone, String uid, String name) {
        if (mEncryptedPrefs == null) return;
        mEncryptedPrefs.edit()
                .putBoolean(KEY_IS_LOGGED_IN, loggedIn)
                .putString(KEY_USER_PHONE, phone != null ? phone : "")
                .putString(KEY_USER_UID, uid != null ? uid : "")
                .putString(KEY_CUSTOMER_NAME, (name != null && !name.trim().isEmpty()) ? name.trim() : "CallPay Customer")
                .commit();
    }

    public synchronized void setCustomerName(String name) {
        if (mEncryptedPrefs == null) return;
        mEncryptedPrefs.edit()
                .putString(KEY_CUSTOMER_NAME, (name != null && !name.trim().isEmpty()) ? name.trim() : "CallPay Customer")
                .commit();
    }

    public synchronized String getUserPhone() {
        if (mEncryptedPrefs == null) return "+91 9999999999";
        return mEncryptedPrefs.getString(KEY_USER_PHONE, "+91 9999999999");
    }

    public synchronized boolean isMerchantOnboarded() {
        if (mEncryptedPrefs == null) return false;
        return mEncryptedPrefs.getBoolean(KEY_IS_MERCHANT_ONBOARDED, false);
    }

    public synchronized void setMerchantOnboarded(boolean onboarded, String merchantId, String merchantName) {
        if (mEncryptedPrefs == null) return;
        mEncryptedPrefs.edit()
                .putBoolean(KEY_IS_MERCHANT_ONBOARDED, onboarded)
                .putString(KEY_MERCHANT_ID, merchantId != null ? merchantId : "MERCHANT_CALLPAY_01")
                .putString(KEY_MERCHANT_NAME, merchantName != null ? merchantName : "My Merchant Store")
                .commit();
    }

    public synchronized void saveUpiPayout(String upiId) {
        if (mEncryptedPrefs == null) return;
        mEncryptedPrefs.edit()
                .putString(KEY_PAYOUT_TYPE, "UPI")
                .putString(KEY_PAYOUT_UPI_ID, upiId != null ? upiId : "")
                .commit();
    }

    public synchronized void saveBankPayout(String holderName, String accountNumber, String ifsc) {
        if (mEncryptedPrefs == null) return;
        mEncryptedPrefs.edit()
                .putString(KEY_PAYOUT_TYPE, "BANK_ACCOUNT")
                .putString(KEY_PAYOUT_ACCOUNT_HOLDER, holderName != null ? holderName : "")
                .putString(KEY_PAYOUT_ACCOUNT_NUMBER, accountNumber != null ? accountNumber : "")
                .putString(KEY_PAYOUT_IFSC, ifsc != null ? ifsc : "")
                .commit();
    }

    public synchronized String getPayoutType() {
        if (mEncryptedPrefs == null) return "UPI";
        return mEncryptedPrefs.getString(KEY_PAYOUT_TYPE, "UPI");
    }

    public synchronized String getPayoutUpiId() {
        if (mEncryptedPrefs == null) return "";
        return mEncryptedPrefs.getString(KEY_PAYOUT_UPI_ID, "");
    }

    public synchronized String getPayoutAccountHolder() {
        if (mEncryptedPrefs == null) return "";
        return mEncryptedPrefs.getString(KEY_PAYOUT_ACCOUNT_HOLDER, "");
    }

    public synchronized String getPayoutAccountNumber() {
        if (mEncryptedPrefs == null) return "";
        return mEncryptedPrefs.getString(KEY_PAYOUT_ACCOUNT_NUMBER, "");
    }

    public synchronized String getPayoutIfsc() {
        if (mEncryptedPrefs == null) return "";
        return mEncryptedPrefs.getString(KEY_PAYOUT_IFSC, "");
    }

    public synchronized void logout() {
        if (mEncryptedPrefs == null) return;
        mEncryptedPrefs.edit()
                .putBoolean(KEY_IS_LOGGED_IN, false)
                .commit();
    }
}
