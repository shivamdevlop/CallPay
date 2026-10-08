package com.example;

import android.app.Application;
import android.util.Log;

import com.example.data.local.AppDatabase;
import com.example.security.KeystoreManager;
import com.example.security.WalletManager;
import com.example.sync.SyncManager;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreSettings;
import com.google.firebase.firestore.PersistentCacheSettings;

/**
 * CallPay Application Base Class.
 * Initializes the Android Keystore, Secure Wallet Vault, Firebase App & Firestore Offline Persistence,
 * and background WorkManager synchronization.
 */
public class CallPayApplication extends Application {

    private static final String TAG = "CallPayApplication";

    @Override
    public void onCreate() {
        super.onCreate();

        Log.d(TAG, "Initializing CallPay Application...");

        // 1. Initialize Firebase with Fallback for Sandbox / Offline environments
        try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                try {
                    FirebaseApp.initializeApp(this);
                } catch (Exception ignored) {}

                if (FirebaseApp.getApps(this).isEmpty()) {
                    FirebaseOptions options = new FirebaseOptions.Builder()
                            .setApplicationId("1:120272285935:android:callpayvault")
                            .setApiKey("AIzaSyCallPayOfflineVaultKey_99812")
                            .setProjectId("callpay-vault")
                            .build();
                    FirebaseApp.initializeApp(this, options);
                    Log.d(TAG, "Initialized default FirebaseApp with fallback options.");
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error initializing FirebaseApp", e);
        }

        // 2. Initialize Android Keystore System
        KeystoreManager.getInstance();

        // 3. Initialize EncryptedSharedPreferences Wallet Manager
        WalletManager.getInstance(this);

        // 4. Initialize Local Room Database Vault
        AppDatabase.getInstance(this);

        // 5. Configure Cloud Firestore with Explicit Offline Persistence
        try {
            FirebaseFirestore firestore = FirebaseFirestore.getInstance();
            FirebaseFirestoreSettings settings = new FirebaseFirestoreSettings.Builder()
                    .setLocalCacheSettings(PersistentCacheSettings.newBuilder().setSizeBytes(100 * 1024 * 1024).build())
                    .build();
            firestore.setFirestoreSettings(settings);
            Log.d(TAG, "Cloud Firestore configured with 100MB offline persistent cache.");
        } catch (Exception e) {
            Log.w(TAG, "Firestore initialization warning (normal if offline/no google-services)", e);
        }

        // 6. Schedule Background Periodic WorkManager Sync
        SyncManager.schedulePeriodicSync(this);
    }
}
