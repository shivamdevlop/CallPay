package com.example.scanner;

import android.annotation.SuppressLint;
import android.media.Image;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;

import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.BarcodeScannerOptions;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;

import java.util.List;

/**
 * CameraX ImageAnalysis analyzer using Google ML Kit Barcode Scanning API
 * for 100% offline QR code detection and merchant ID extraction.
 */
public class QrCodeAnalyzer implements ImageAnalysis.Analyzer {

    private static final String TAG = "QrCodeAnalyzer";

    public interface OnQrCodeScannedListener {
        void onQrCodeScanned(String rawValue);
    }

    private final OnQrCodeScannedListener mListener;
    private final BarcodeScanner mScanner;
    private boolean mIsScanning = true;

    public QrCodeAnalyzer(OnQrCodeScannedListener listener) {
        this.mListener = listener;
        BarcodeScannerOptions options = new BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE, Barcode.FORMAT_ALL_FORMATS)
                .build();
        this.mScanner = BarcodeScanning.getClient(options);
    }

    public void setScanningEnabled(boolean enabled) {
        this.mIsScanning = enabled;
    }

    @Override
    @SuppressLint("UnsafeOptInUsageError")
    public void analyze(@NonNull ImageProxy imageProxy) {
        if (!mIsScanning) {
            imageProxy.close();
            return;
        }

        Image mediaImage = imageProxy.getImage();
        if (mediaImage != null) {
            InputImage image = InputImage.fromMediaImage(
                    mediaImage,
                    imageProxy.getImageInfo().getRotationDegrees()
            );

            mScanner.process(image)
                    .addOnSuccessListener(new OnSuccessListener<List<Barcode>>() {
                        @Override
                        public void onSuccess(List<Barcode> barcodes) {
                            if (mIsScanning && barcodes != null && !barcodes.isEmpty()) {
                                for (Barcode barcode : barcodes) {
                                    String raw = barcode.getRawValue();
                                    if (raw != null && !raw.trim().isEmpty()) {
                                        Log.d(TAG, "Successfully detected QR: " + raw);
                                        mIsScanning = false;
                                        if (mListener != null) {
                                            mListener.onQrCodeScanned(raw);
                                        }
                                        break;
                                    }
                                }
                            }
                            imageProxy.close();
                        }
                    })
                    .addOnFailureListener(new OnFailureListener() {
                        @Override
                        public void onFailure(@NonNull Exception e) {
                            Log.e(TAG, "Barcode scanner processing error", e);
                            imageProxy.close();
                        }
                    });
        } else {
            imageProxy.close();
        }
    }
}
