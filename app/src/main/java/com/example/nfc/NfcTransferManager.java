package com.example.nfc;

import android.content.Context;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.Ndef;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * NFC Transfer Manager for tap-to-pay offline token exchange.
 */
public class NfcTransferManager {

    private static final String TAG = "NfcTransferManager";
    public static final String MIME_CALLPAY = "application/vnd.com.example.callpay";

    private final Context mContext;
    private final NfcAdapter mNfcAdapter;

    public NfcTransferManager(Context context) {
        this.mContext = context.getApplicationContext();
        this.mNfcAdapter = NfcAdapter.getDefaultAdapter(mContext);
    }

    public boolean isNfcSupported() {
        return mNfcAdapter != null;
    }

    public boolean isNfcEnabled() {
        return mNfcAdapter != null && mNfcAdapter.isEnabled();
    }

    /**
     * Creates an NDEF message wrapping the signed cryptographic JSON token.
     */
    public static NdefMessage createNdefMessage(@NonNull String jsonPayload) {
        byte[] mimeBytes = MIME_CALLPAY.getBytes(StandardCharsets.US_ASCII);
        byte[] payloadBytes = jsonPayload.getBytes(StandardCharsets.UTF_8);
        NdefRecord record = new NdefRecord(
                NdefRecord.TNF_MIME_MEDIA,
                mimeBytes,
                new byte[0],
                payloadBytes
        );
        return new NdefMessage(new NdefRecord[]{record});
    }

    /**
     * Extracts the JSON payment payload from an incoming NDEF message.
     */
    @Nullable
    public static String extractPayloadFromNdef(@NonNull NdefMessage ndefMessage) {
        try {
            NdefRecord[] records = ndefMessage.getRecords();
            if (records != null && records.length > 0) {
                byte[] payloadBytes = records[0].getPayload();
                return new String(payloadBytes, StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error extracting payload from NDEF", e);
        }
        return null;
    }
}
