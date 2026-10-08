package com.example.data.local.entity;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/**
 * Production-ready Room Database Entity for local offline transaction persistence.
 * Tracks transaction token payload, cryptographic signatures, merchant/customer identifiers,
 * and deferred settlement synchronization lifecycle states.
 */
@Entity(
    tableName = "transactions",
    indices = {
        @Index(value = {"merchant_id"}),
        @Index(value = {"customer_id"}),
        @Index(value = {"sync_status"}),
        @Index(value = {"timestamp"})
    }
)
public class TransactionEntity {

    public static final String STATUS_SYNC_PENDING = "SYNC_PENDING";
    public static final String STATUS_SYNC_SUCCESS = "SYNC_SUCCESS";
    public static final String STATUS_SYNC_FAILED = "SYNC_FAILED";

    @PrimaryKey
    @NonNull
    @ColumnInfo(name = "transaction_id")
    private String transactionId;

    @NonNull
    @ColumnInfo(name = "merchant_id")
    private String merchantId;

    @NonNull
    @ColumnInfo(name = "customer_id")
    private String customerId;

    @ColumnInfo(name = "amount")
    private double amount;

    @ColumnInfo(name = "timestamp")
    private long timestamp;

    @NonNull
    @ColumnInfo(name = "signature")
    private String signature;

    @NonNull
    @ColumnInfo(name = "public_key")
    private String publicKey;

    @NonNull
    @ColumnInfo(name = "sync_status")
    private String syncStatus;

    @NonNull
    @ColumnInfo(name = "payload_json")
    private String payloadJson;

    @ColumnInfo(name = "created_at")
    private long createdAt;

    @Nullable
    @ColumnInfo(name = "synced_at")
    private Long syncedAt;

    @Nullable
    @ColumnInfo(name = "merchant_name")
    private String merchantName;

    @Nullable
    @ColumnInfo(name = "customer_name")
    private String customerName;

    @Nullable
    @ColumnInfo(name = "retry_count")
    private int retryCount;

    public TransactionEntity(
            @NonNull String transactionId,
            @NonNull String merchantId,
            @NonNull String customerId,
            double amount,
            long timestamp,
            @NonNull String signature,
            @NonNull String publicKey,
            @NonNull String syncStatus,
            @NonNull String payloadJson,
            long createdAt,
            @Nullable Long syncedAt,
            @Nullable String merchantName,
            @Nullable String customerName,
            int retryCount
    ) {
        this.transactionId = transactionId;
        this.merchantId = merchantId;
        this.customerId = customerId;
        this.amount = amount;
        this.timestamp = timestamp;
        this.signature = signature;
        this.publicKey = publicKey;
        this.syncStatus = syncStatus;
        this.payloadJson = payloadJson;
        this.createdAt = createdAt;
        this.syncedAt = syncedAt;
        this.merchantName = merchantName;
        this.customerName = customerName;
        this.retryCount = retryCount;
    }

    @androidx.room.Ignore
    public TransactionEntity(
            @NonNull String transactionId,
            @NonNull String merchantId,
            @NonNull String customerId,
            double amount,
            long timestamp,
            @NonNull String signature,
            @NonNull String publicKey,
            @NonNull String syncStatus,
            @NonNull String payloadJson,
            long createdAt,
            @Nullable Long syncedAt,
            @Nullable String merchantName,
            int retryCount
    ) {
        this(transactionId, merchantId, customerId, amount, timestamp, signature, publicKey, syncStatus, payloadJson, createdAt, syncedAt, merchantName, null, retryCount);
    }

    @NonNull
    public String getTransactionId() {
        return transactionId;
    }

    public void setTransactionId(@NonNull String transactionId) {
        this.transactionId = transactionId;
    }

    @NonNull
    public String getMerchantId() {
        return merchantId;
    }

    public void setMerchantId(@NonNull String merchantId) {
        this.merchantId = merchantId;
    }

    @NonNull
    public String getCustomerId() {
        return customerId;
    }

    public void setCustomerId(@NonNull String customerId) {
        this.customerId = customerId;
    }

    public double getAmount() {
        return amount;
    }

    public void setAmount(double amount) {
        this.amount = amount;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }

    @NonNull
    public String getSignature() {
        return signature;
    }

    public void setSignature(@NonNull String signature) {
        this.signature = signature;
    }

    @NonNull
    public String getPublicKey() {
        return publicKey;
    }

    public void setPublicKey(@NonNull String publicKey) {
        this.publicKey = publicKey;
    }

    @NonNull
    public String getSyncStatus() {
        return syncStatus;
    }

    public void setSyncStatus(@NonNull String syncStatus) {
        this.syncStatus = syncStatus;
    }

    @NonNull
    public String getPayloadJson() {
        return payloadJson;
    }

    public void setPayloadJson(@NonNull String payloadJson) {
        this.payloadJson = payloadJson;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(long createdAt) {
        this.createdAt = createdAt;
    }

    @Nullable
    public Long getSyncedAt() {
        return syncedAt;
    }

    public void setSyncedAt(@Nullable Long syncedAt) {
        this.syncedAt = syncedAt;
    }

    @Nullable
    public String getMerchantName() {
        return merchantName;
    }

    public void setMerchantName(@Nullable String merchantName) {
        this.merchantName = merchantName;
    }

    @Nullable
    public String getCustomerName() {
        return customerName;
    }

    public void setCustomerName(@Nullable String customerName) {
        this.customerName = customerName;
    }

    public int getRetryCount() {
        return retryCount;
    }

    public void setRetryCount(int retryCount) {
        this.retryCount = retryCount;
    }
}
