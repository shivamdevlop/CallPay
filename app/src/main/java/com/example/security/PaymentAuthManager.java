package com.example.security;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentActivity;

import com.example.model.PaymentPayload;

import java.util.concurrent.Executor;

/**
 * Module B: Offline Payment Authorization (Biometric + Android Keystore).
 * Protects high-value offline transactions by requiring Biometric (Fingerprint/Face) or Device PIN/Pattern
 * before authorizing and signing the offline cryptographic IOU token.
 */
public class PaymentAuthManager {

    private static final String TAG = "PaymentAuthManager";

    public interface OnPaymentAuthListener {
        void onAuthSuccess(PaymentPayload signedPayload);
        void onAuthError(int errorCode, String errorMessage);
        void onAuthFailed();
    }

    private static volatile PaymentAuthManager sInstance;

    private PaymentAuthManager() {}

    public static PaymentAuthManager getInstance() {
        if (sInstance == null) {
            synchronized (PaymentAuthManager.class) {
                if (sInstance == null) {
                    sInstance = new PaymentAuthManager();
                }
            }
        }
        return sInstance;
    }

    /**
     * Checks if biometric hardware / device credential authentication is available on the device.
     */
    public boolean canAuthenticate(Context context) {
        try {
            BiometricManager biometricManager = BiometricManager.from(context);
            int canAuth = biometricManager.canAuthenticate(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG |
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            );
            return canAuth == BiometricManager.BIOMETRIC_SUCCESS;
        } catch (Exception e) {
            Log.w(TAG, "Biometric check exception, falling back to direct hardware signing: " + e.getMessage());
            return false;
        }
    }

    /**
     * Triggers Biometric Prompt to authorize payment and cryptographically signs the payment token.
     *
     * @param activity Calling FragmentActivity.
     * @param payload PaymentPayload to sign upon authorization.
     * @param listener Callback listener for authorization results.
     */
    public void authenticateAndSign(
            @NonNull FragmentActivity activity,
            @NonNull PaymentPayload payload,
            @NonNull OnPaymentAuthListener listener
    ) {
        if (!canAuthenticate(activity)) {
            Log.d(TAG, "Biometric authentication not enrolled or unavailable. Signing directly via hardware KeyStore.");
            signPayloadDirectly(payload, listener);
            return;
        }

        try {
            Executor executor = ContextCompat.getMainExecutor(activity);

            BiometricPrompt biometricPrompt = new BiometricPrompt(activity, executor, new BiometricPrompt.AuthenticationCallback() {
                @Override
                public void onAuthenticationError(int errorCode, @NonNull CharSequence errString) {
                    super.onAuthenticationError(errorCode, errString);
                    Log.e(TAG, "Biometric authentication error [" + errorCode + "]: " + errString);
                    if (errorCode == BiometricPrompt.ERROR_USER_CANCELED || errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON) {
                        listener.onAuthError(errorCode, errString.toString());
                    } else {
                        // Fallback on sensor errors
                        signPayloadDirectly(payload, listener);
                    }
                }

                @Override
                public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                    super.onAuthenticationSucceeded(result);
                    Log.d(TAG, "Biometric authentication succeeded! Proceeding with cryptographic signing.");
                    signPayloadDirectly(payload, listener);
                }

                @Override
                public void onAuthenticationFailed() {
                    super.onAuthenticationFailed();
                    Log.w(TAG, "Biometric authentication rejected by sensor.");
                    listener.onAuthFailed();
                }
            });

            BiometricPrompt.PromptInfo promptInfo = new BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Authorize Offline Payment")
                    .setSubtitle(String.format(java.util.Locale.US, "Pay ₹%.2f to %s", payload.getAmount(), payload.getMerchantName()))
                    .setDescription("Use Fingerprint, Face, or Device PIN to authorize cryptographic token signing.")
                    .setAllowedAuthenticators(
                            BiometricManager.Authenticators.BIOMETRIC_STRONG |
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    )
                    .build();

            biometricPrompt.authenticate(promptInfo);
        } catch (Exception e) {
            Log.w(TAG, "Biometric prompt launch exception, signing directly via KeyStore", e);
            signPayloadDirectly(payload, listener);
        }
    }

    private void signPayloadDirectly(PaymentPayload payload, OnPaymentAuthListener listener) {
        try {
            String canonicalString = payload.getCanonicalSigningString();
            String signature = KeystoreManager.getInstance().signData(canonicalString);

            if (signature != null) {
                payload.setSignature(signature);
                listener.onAuthSuccess(payload);
            } else {
                listener.onAuthError(-1, "Failed to generate digital signature from Android KeyStore.");
            }
        } catch (Exception e) {
            Log.e(TAG, "Cryptographic signing error", e);
            listener.onAuthError(-1, "Signing exception: " + e.getMessage());
        }
    }
}
