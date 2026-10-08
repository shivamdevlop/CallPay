package com.example.p2p;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.text.format.Formatter;
import android.util.Log;

import androidx.annotation.NonNull;

import com.example.model.PaymentPayload;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * High-speed, zero-internet Local P2P Server for Merchant Terminals.
 * Listens on port 8899 on Wi-Fi, Local Hotspot, or LAN.
 * Allows customer devices to instantly beam signed RSA cryptographic tokens
 * directly to the merchant terminal in <50ms with zero configuration.
 */
public class LocalP2pServer {

    private static final String TAG = "LocalP2pServer";
    public static final int PORT = 8899;

    public interface OnPaymentReceivedListener {
        void onPaymentReceived(@NonNull PaymentPayload payload, @NonNull String rawJson);
    }

    private ServerSocket mServerSocket;
    private boolean mIsRunning = false;
    private final ExecutorService mExecutor = Executors.newCachedThreadPool();
    private OnPaymentReceivedListener mListener;

    public void setOnPaymentReceivedListener(OnPaymentReceivedListener listener) {
        this.mListener = listener;
    }

    public synchronized void start() {
        if (mIsRunning) return;
        mIsRunning = true;

        mExecutor.execute(() -> {
            try {
                mServerSocket = new ServerSocket(PORT);
                Log.d(TAG, "Local P2P Merchant Server started on port " + PORT);

                while (mIsRunning && !mServerSocket.isClosed()) {
                    Socket socket = mServerSocket.accept();
                    mExecutor.execute(() -> handleClientSocket(socket));
                }
            } catch (Exception e) {
                if (mIsRunning) {
                    Log.e(TAG, "Server socket error", e);
                }
            }
        });
    }

    private void handleClientSocket(Socket socket) {
        try {
            socket.setSoTimeout(6000);
            java.io.InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            byte[] buffer = new byte[8192];
            int bytesRead = in.read(buffer);
            if (bytesRead <= 0) {
                socket.close();
                return;
            }

            String received = new String(buffer, 0, bytesRead, StandardCharsets.UTF_8).trim();
            Log.d(TAG, "Raw Local P2P incoming data: " + received);

            String jsonPayload = null;

            // Check if it's direct JSON or wrapped in HTTP POST
            if (received.startsWith("{") && received.endsWith("}")) {
                jsonPayload = received;
            } else if (received.contains("{") && received.contains("}")) {
                int start = received.indexOf('{');
                int end = received.lastIndexOf('}');
                if (start >= 0 && end > start) {
                    jsonPayload = received.substring(start, end + 1).trim();
                }
            }

            PaymentPayload payload = jsonPayload != null ? PaymentPayload.fromJson(jsonPayload) : null;
            if (payload != null) {
                Log.d(TAG, "Successfully parsed payment payload for tx: " + payload.getTransactionId());

                String responseBody = "{\"status\":\"SUCCESS\",\"transaction_id\":\"" + payload.getTransactionId() + "\"}";
                byte[] responseBytes = (responseBody + "\n").getBytes(StandardCharsets.UTF_8);

                // Send both HTTP header and raw JSON friendly response
                String fullResponse = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: application/json\r\n" +
                        "Content-Length: " + responseBytes.length + "\r\n" +
                        "Connection: close\r\n\r\n" +
                        responseBody + "\n";

                out.write(fullResponse.getBytes(StandardCharsets.UTF_8));
                out.flush();

                if (mListener != null) {
                    mListener.onPaymentReceived(payload, jsonPayload);
                }
            } else {
                String errResponse = "HTTP/1.1 400 Bad Request\r\n\r\n{\"status\":\"ERROR\"}\n";
                out.write(errResponse.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }

            socket.close();
        } catch (Exception e) {
            Log.e(TAG, "Error handling P2P client socket", e);
            try {
                socket.close();
            } catch (Exception ignored) {}
        }
    }

    public synchronized void stop() {
        mIsRunning = false;
        if (mServerSocket != null) {
            try {
                mServerSocket.close();
            } catch (Exception ignored) {}
        }
    }

    /**
     * Finds the local IP address of this device (Wi-Fi, Hotspot, or LAN).
     */
    public static String getLocalIpAddress(Context context) {
        try {
            List<NetworkInterface> interfaces = Collections.list(NetworkInterface.getNetworkInterfaces());
            // Prioritize Wi-Fi, Hotspot (ap/wlan), Ethernet, and USB Tethering interfaces
            for (NetworkInterface intf : interfaces) {
                String name = intf.getName().toLowerCase();
                if (name.contains("wlan") || name.contains("ap") || name.contains("eth") || name.contains("rndis") || name.contains("p2p")) {
                    for (InetAddress addr : Collections.list(intf.getInetAddresses())) {
                        if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) {
                            String sAddr = addr.getHostAddress();
                            if (sAddr != null && !sAddr.isEmpty() && !sAddr.startsWith("127.")) {
                                return sAddr;
                            }
                        }
                    }
                }
            }

            for (NetworkInterface intf : interfaces) {
                for (InetAddress addr : Collections.list(intf.getInetAddresses())) {
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) {
                        String sAddr = addr.getHostAddress();
                        if (sAddr != null && !sAddr.isEmpty() && !sAddr.startsWith("127.")) {
                            return sAddr;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return "127.0.0.1";
    }
}
