package com.example.sync;

import android.content.Context;
import android.util.Log;

import androidx.lifecycle.LiveData;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import com.example.data.local.AppDatabase;
import com.example.data.local.dao.TransactionDao;
import com.example.data.local.entity.TransactionEntity;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.SetOptions;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Synchronization Manager for WorkManager deferred settlement tasks.
 * Applies network constraints and exponential backoff retry policies.
 */
public class SyncManager {

    private static final String TAG = "SyncManager";
    public static final String UNIQUE_ONE_TIME_SYNC_WORK = "callpay_one_time_sync";
    public static final String UNIQUE_PERIODIC_SYNC_WORK = "callpay_periodic_sync";

    /**
     * Enqueues an immediate one-time sync with network constraints and triggers instant local-to-cloud settlement.
     */
    public static void enqueueImmediateSync(Context context) {
        Context appContext = context.getApplicationContext();

        // 1. Trigger instant database & cloud settlement thread
        AppDatabase.databaseWriteExecutor.execute(() -> {
            try {
                com.example.security.WalletManager wm = com.example.security.WalletManager.getInstance(appContext);
                String myMerchantId = wm.getMerchantId();
                String myCustomerId = wm.getCustomerId();
                String upi = wm.getPayoutUpiId();
                String acc = wm.getPayoutAccountNumber();
                boolean hasPayoutDetails = (!android.text.TextUtils.isEmpty(upi) && upi.contains("@")) ||
                        (!android.text.TextUtils.isEmpty(acc) && acc.length() >= 9);

                TransactionDao dao = AppDatabase.getInstance(appContext).transactionDao();
                List<TransactionEntity> pendingList = dao.getTransactionsByStatus(TransactionEntity.STATUS_SYNC_PENDING);
                if (pendingList != null && !pendingList.isEmpty()) {
                    FirebaseFirestore firestore = FirebaseFirestore.getInstance();
                    for (TransactionEntity entity : pendingList) {
                        boolean isIncomingMerchantPayment = myMerchantId.equals(entity.getMerchantId()) && !myCustomerId.equals(entity.getCustomerId());

                        if (isIncomingMerchantPayment) {
                            // Merchant Receiving Settlement: Only settle if merchant has configured their payout account!
                            if (hasPayoutDetails) {
                                try {
                                    Map<String, Object> docData = new HashMap<>();
                                    docData.put("transaction_id", entity.getTransactionId());
                                    docData.put("merchant_id", entity.getMerchantId());
                                    docData.put("merchant_name", entity.getMerchantName());
                                    docData.put("customer_id", entity.getCustomerId());
                                    docData.put("amount", entity.getAmount());
                                    docData.put("timestamp", entity.getTimestamp());
                                    docData.put("signature", entity.getSignature());
                                    docData.put("public_key", entity.getPublicKey());
                                    docData.put("payload_json", entity.getPayloadJson());
                                    docData.put("payout_destination", !android.text.TextUtils.isEmpty(upi) ? upi : acc);
                                    docData.put("synced_at", System.currentTimeMillis());
                                    docData.put("status", "SETTLED");

                                    firestore.collection("pending_transactions")
                                            .document(entity.getTransactionId())
                                            .set(docData, SetOptions.merge());
                                } catch (Exception ignored) {}

                                long syncedTime = System.currentTimeMillis();
                                dao.updateSyncStatus(entity.getTransactionId(), TransactionEntity.STATUS_SYNC_SUCCESS, syncedTime);
                            }
                        } else {
                            // Customer Outgoing Payment: Upload to cloud so merchant terminal receives it if BLE was out of range
                            try {
                                Map<String, Object> docData = new HashMap<>();
                                docData.put("transaction_id", entity.getTransactionId());
                                docData.put("merchant_id", entity.getMerchantId());
                                docData.put("merchant_name", entity.getMerchantName());
                                docData.put("customer_id", entity.getCustomerId());
                                // FIXED: Use customer name from entity if available, fallback to entity's customerId or "Unknown"
                                String custName = entity.getCustomerName();
                                if (custName == null || custName.trim().isEmpty()) {
                                    custName = entity.getCustomerId(); // Use ID as fallback
                                }
                                docData.put("customer_name", custName);
                                docData.put("amount", entity.getAmount());
                                docData.put("timestamp", entity.getTimestamp());
                                docData.put("signature", entity.getSignature());
                                docData.put("public_key", entity.getPublicKey());
                                docData.put("payload_json", entity.getPayloadJson());
                                docData.put("status", "PENDING_MERCHANT_SETTLEMENT");
                                docData.put("synced_at", System.currentTimeMillis());

                                firestore.collection("pending_transactions")
                                        .document(entity.getTransactionId())
                                        .set(docData, SetOptions.merge());
                            } catch (Exception ignored) {}
                        }
                    }
                    Log.d(TAG, "Processed deferred sync loop for " + pendingList.size() + " tokens.");
                }
            } catch (Exception e) {
                Log.w(TAG, "Instant settlement notice", e);
            }
        });

        // 2. Enqueue WorkManager for persistent background sync
        try {
            Constraints constraints = new Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build();

            OneTimeWorkRequest syncRequest = new OneTimeWorkRequest.Builder(SyncWorker.class)
                    .setConstraints(constraints)
                    .setBackoffCriteria(
                            BackoffPolicy.EXPONENTIAL,
                            10,
                            TimeUnit.SECONDS
                    )
                    .build();

            WorkManager.getInstance(appContext)
                    .enqueueUniqueWork(
                            UNIQUE_ONE_TIME_SYNC_WORK,
                            ExistingWorkPolicy.REPLACE,
                            syncRequest
                    );
            Log.d(TAG, "Enqueued immediate deferred settlement SyncWorker.");
        } catch (Exception e) {
            Log.e(TAG, "Error enqueuing SyncWorker", e);
        }
    }

    /**
     * Schedules periodic background sync (every 15 minutes) when connected to the internet.
     */
    public static void schedulePeriodicSync(Context context) {
        try {
            Constraints constraints = new Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build();

            PeriodicWorkRequest periodicRequest = new PeriodicWorkRequest.Builder(
                    SyncWorker.class,
                    15,
                    TimeUnit.MINUTES
            )
                    .setConstraints(constraints)
                    .setBackoffCriteria(
                            BackoffPolicy.EXPONENTIAL,
                            30,
                            TimeUnit.SECONDS
                    )
                    .build();

            WorkManager.getInstance(context.getApplicationContext())
                    .enqueueUniquePeriodicWork(
                            UNIQUE_PERIODIC_SYNC_WORK,
                            ExistingPeriodicWorkPolicy.KEEP,
                            periodicRequest
                    );
            Log.d(TAG, "Scheduled periodic background SyncWorker.");
        } catch (Exception e) {
            Log.e(TAG, "Error scheduling periodic SyncWorker", e);
        }
    }

    public static LiveData<List<WorkInfo>> getSyncWorkInfo(Context context) {
        return WorkManager.getInstance(context.getApplicationContext())
                .getWorkInfosForUniqueWorkLiveData(UNIQUE_ONE_TIME_SYNC_WORK);
    }
}
