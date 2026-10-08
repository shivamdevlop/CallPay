package com.example.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/**
 * The cryptographic offline IOU payment token exchanged peer-to-peer via BLE/NFC.
 */
public class PaymentPayload implements Serializable {

    @SerializedName("transaction_id")
    private String transactionId;

    @SerializedName("merchant_id")
    private String merchantId;

    @SerializedName("merchant_name")
    private String merchantName;

    @SerializedName("customer_id")
    private String customerId;

    @SerializedName("customer_name")
    private String customerName;

    @SerializedName("amount")
    private double amount;

    @SerializedName("currency")
    private String currency;

    @SerializedName("timestamp")
    private long timestamp;

    @SerializedName("nonce")
    private String nonce;

    @SerializedName("public_key")
    private String publicKey;

    @SerializedName("signature")
    private String signature;

    public PaymentPayload() {
        // Default constructor for serialization
    }

    public PaymentPayload(
            @NonNull String merchantId,
            @Nullable String merchantName,
            @NonNull String customerId,
            double amount,
            @NonNull String publicKey
    ) {
        this.transactionId = "TXN_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
        this.merchantId = merchantId;
        this.merchantName = merchantName != null ? merchantName : "Merchant Store";
        this.customerId = customerId;
        this.amount = amount;
        this.currency = "INR";
        this.timestamp = System.currentTimeMillis();
        this.nonce = UUID.randomUUID().toString();
        this.publicKey = publicKey;
        this.signature = "";
    }

    /**
     * Canonical string representation used for cryptographic signing and verification.
     * Guarantees consistent byte ordering across Android Keystore and Node.js Cloud backend.
     */
    public String getCanonicalSigningString() {
        return "transaction_id=" + transactionId +
                "&merchant_id=" + merchantId +
                "&customer_id=" + customerId +
                "&amount=" + String.format(java.util.Locale.US, "%.2f", amount) +
                "&currency=" + currency +
                "&timestamp=" + timestamp +
                "&nonce=" + nonce;
    }

    public String toJson() {
        return new Gson().toJson(this);
    }

    public static PaymentPayload fromJson(String json) {
        try {
            return new Gson().fromJson(json, PaymentPayload.class);
        } catch (Exception e) {
            return null;
        }
    }

    public String getTransactionId() {
        return transactionId;
    }

    public void setTransactionId(String transactionId) {
        this.transactionId = transactionId;
    }

    public String getMerchantId() {
        return merchantId;
    }

    public void setMerchantId(String merchantId) {
        this.merchantId = merchantId;
    }

    public String getMerchantName() {
        return merchantName;
    }

    public void setMerchantName(String merchantName) {
        this.merchantName = merchantName;
    }

    public String getCustomerId() {
        return customerId;
    }

    public void setCustomerId(String customerId) {
        this.customerId = customerId;
    }

    public String getCustomerName() {
        return customerName;
    }

    public void setCustomerName(String customerName) {
        this.customerName = customerName;
    }

    public double getAmount() {
        return amount;
    }

    public void setAmount(double amount) {
        this.amount = amount;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }

    public String getNonce() {
        return nonce;
    }

    public void setNonce(String nonce) {
        this.nonce = nonce;
    }

    public String getPublicKey() {
        return publicKey;
    }

    public void setPublicKey(String publicKey) {
        this.publicKey = publicKey;
    }

    public String getSignature() {
        return signature;
    }

    public void setSignature(String signature) {
        this.signature = signature;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        PaymentPayload that = (PaymentPayload) o;
        return Objects.equals(transactionId, that.transactionId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(transactionId);
    }
}
