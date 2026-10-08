package com.example.p2p;

import android.util.Log;

import androidx.annotation.NonNull;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Local P2P Client for high-speed offline token transmission.
 * Connects directly to the Merchant POS Terminal's local IP and port
 * over Local Wi-Fi or Hotspot.
 */
public class LocalP2pClient {

    private static final String TAG = "LocalP2pClient";
    private static final ExecutorService sExecutor = Executors.newCachedThreadPool();

    public interface P2pTransferCallback {
        void onSuccess(String transactionId);
        void onFailure(String error);
    }

    public static void sendPaymentTokenAsync(
            @NonNull String ipAddress,
            int port,
            @NonNull String jsonPayload,
            @NonNull String transactionId,
            @NonNull P2pTransferCallback callback
    ) {
        sExecutor.execute(() -> {
            // Channel A: Direct Raw TCP Socket (fastest, bypasses all cleartext HTTP policies)
            try (java.net.Socket socket = new java.net.Socket()) {
                socket.connect(new java.net.InetSocketAddress(ipAddress, port), 2000);
                socket.setSoTimeout(3000);
                OutputStream os = socket.getOutputStream();
                os.write((jsonPayload + "\n").getBytes(StandardCharsets.UTF_8));
                os.flush();

                byte[] respBuf = new byte[1024];
                int read = socket.getInputStream().read(respBuf);
                if (read > 0) {
                    String resp = new String(respBuf, 0, read, StandardCharsets.UTF_8);
                    if (resp.contains("SUCCESS") || resp.contains("200 OK")) {
                        Log.d(TAG, "Direct TCP Socket payment succeeded to " + ipAddress + ":" + port);
                        callback.onSuccess(transactionId);
                        return;
                    }
                }
            } catch (Exception sockEx) {
                Log.d(TAG, "Direct TCP Socket tried, proceeding to HTTP fallback: " + sockEx.getMessage());
            }

            // Channel B: HTTP POST /pay Fallback
            HttpURLConnection conn = null;
            try {
                URL url = new URL("http://" + ipAddress + ":" + port + "/pay");
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setConnectTimeout(2500);
                conn.setReadTimeout(3000);
                conn.setDoOutput(true);
                conn.setDoInput(true);

                byte[] bodyBytes = jsonPayload.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bodyBytes.length);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bodyBytes);
                    os.flush();
                }

                int responseCode = conn.getResponseCode();
                if (responseCode == HttpURLConnection.HTTP_OK) {
                    Log.d(TAG, "Local P2P HTTP payment successfully transmitted to " + ipAddress + ":" + port);
                    callback.onSuccess(transactionId);
                } else {
                    callback.onFailure("P2P server returned code: " + responseCode);
                }
            } catch (Exception e) {
                Log.w(TAG, "Local P2P connection to " + ipAddress + ":" + port + " skipped/failed: " + e.getMessage());
                callback.onFailure(e.getMessage());
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        });
    }
}
