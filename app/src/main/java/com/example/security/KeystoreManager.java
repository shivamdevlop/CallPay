package com.example.security;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;

/**
 * Android Keystore System Cryptographic Manager.
 * Generates hardware-backed RSA 2048 key pairs inside Android TEE / StrongBox,
 * signs offline IOU tokens cryptographically using SHA256withRSA,
 * and performs strict mathematical signature verification.
 */
public class KeystoreManager {

    private static final String TAG = "KeystoreManager";
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "CallPayOfflineSigningKey_v1";
    private static final String SIGNATURE_ALGORITHM = "SHA256withRSA";

    private static volatile KeystoreManager sInstance;

    private KeystoreManager() {
        initOrGenerateKey();
    }

    public static KeystoreManager getInstance() {
        if (sInstance == null) {
            synchronized (KeystoreManager.class) {
                if (sInstance == null) {
                    sInstance = new KeystoreManager();
                }
            }
        }
        return sInstance;
    }

    /**
     * Initializes the KeyStore and generates a new RSA keypair if not already present.
     */
    private synchronized void initOrGenerateKey() {
        try {
            KeyStore keyStore = KeyStore.getInstance(ANDROID_KEYSTORE);
            keyStore.load(null);

            if (!keyStore.containsAlias(KEY_ALIAS)) {
                Log.d(TAG, "Generating new hardware-backed RSA 2048 keypair in Android KeyStore...");
                KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance(
                        KeyProperties.KEY_ALGORITHM_RSA,
                        ANDROID_KEYSTORE
                );

                KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                        KEY_ALIAS,
                        KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY
                )
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                        .setKeySize(2048)
                        .setUserAuthenticationRequired(false) // Offline seamless settlement
                        .build();

                keyPairGenerator.initialize(spec);
                keyPairGenerator.generateKeyPair();
                Log.d(TAG, "RSA KeyPair successfully generated with alias: " + KEY_ALIAS);
            } else {
                Log.d(TAG, "RSA KeyPair already exists in Android KeyStore for alias: " + KEY_ALIAS);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error initializing KeystoreManager", e);
        }
    }

    /**
     * Retrieves the Base64-encoded X.509 public key for sharing in payment payloads.
     */
    @Nullable
    public String getPublicKeyBase64() {
        try {
            KeyStore keyStore = KeyStore.getInstance(ANDROID_KEYSTORE);
            keyStore.load(null);

            if (keyStore.containsAlias(KEY_ALIAS)) {
                PublicKey publicKey = keyStore.getCertificate(KEY_ALIAS).getPublicKey();
                byte[] encoded = publicKey.getEncoded();
                return Base64.encodeToString(encoded, Base64.NO_WRAP);
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to retrieve public key", e);
        }
        return null;
    }

    /**
     * Cryptographically signs the raw payload string using the private key residing in Android KeyStore.
     *
     * @param data Canonical data string to sign.
     * @return Base64-encoded digital signature, or null if signing fails.
     */
    @Nullable
    public String signData(@NonNull String data) {
        try {
            KeyStore keyStore = KeyStore.getInstance(ANDROID_KEYSTORE);
            keyStore.load(null);

            KeyStore.Entry entry = keyStore.getEntry(KEY_ALIAS, null);
            if (!(entry instanceof KeyStore.PrivateKeyEntry)) {
                Log.e(TAG, "Alias does not point to PrivateKeyEntry");
                return null;
            }

            PrivateKey privateKey = ((KeyStore.PrivateKeyEntry) entry).getPrivateKey();
            Signature signature = Signature.getInstance(SIGNATURE_ALGORITHM);
            signature.initSign(privateKey);
            signature.update(data.getBytes(StandardCharsets.UTF_8));

            byte[] signatureBytes = signature.sign();
            return Base64.encodeToString(signatureBytes, Base64.NO_WRAP);
        } catch (Exception e) {
            Log.e(TAG, "Failed to sign transaction data", e);
            return null;
        }
    }

    /**
     * Verifies the cryptographic signature against the canonical data and a Base64-encoded X.509 public key.
     * Used by Merchant POS and Cloud backend functions to ensure the token has not been forged or tampered.
     *
     * @param data Canonical data string.
     * @param signatureBase64 Base64 signature.
     * @param publicKeyBase64 Base64 X.509 Public Key.
     * @return true if mathematically valid, false otherwise.
     */
    public boolean verifySignature(
            @NonNull String data,
            @NonNull String signatureBase64,
            @NonNull String publicKeyBase64
    ) {
        try {
            byte[] publicBytes = Base64.decode(publicKeyBase64, Base64.NO_WRAP);
            X509EncodedKeySpec keySpec = new X509EncodedKeySpec(publicBytes);
            KeyFactory keyFactory = KeyFactory.getInstance(KeyProperties.KEY_ALGORITHM_RSA);
            PublicKey publicKey = keyFactory.generatePublic(keySpec);

            Signature signature = Signature.getInstance(SIGNATURE_ALGORITHM);
            signature.initVerify(publicKey);
            signature.update(data.getBytes(StandardCharsets.UTF_8));

            byte[] signatureBytes = Base64.decode(signatureBase64, Base64.NO_WRAP);
            boolean isValid = signature.verify(signatureBytes);
            Log.d(TAG, "Mathematical signature verification result: " + isValid);
            return isValid;
        } catch (Exception e) {
            Log.e(TAG, "Signature verification failed with exception", e);
            return false;
        }
    }
}
