package com.aile.ekran;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Yedek QR tarayıcı: Google'ın tarayıcısı (Play Services) bazı telefonlarda — özellikle Family Link'li
 * çocuk telefonlarında modül inemediği için — "Failed to scan code" verip çalışmıyor. Bu ekran kamerayı
 * doğrudan kullanıp QR'ı kendisi çözer (ek kütüphane yok, sadece zaten var olan zxing çekirdeği).
 * Sonucu EXTRA_RESULT ile geri döndürür.
 */
@SuppressWarnings("deprecation")
public class ScanActivity extends Activity implements SurfaceHolder.Callback, Camera.PreviewCallback {
    static final String EXTRA_RESULT = "result";
    private static final int REQ_CAM = 301;

    private SurfaceView sv;
    private Camera camera;
    private boolean surfaceReady = false;
    private volatile boolean decoding = false;
    private volatile boolean done = false;
    private int pw, ph;
    private HandlerThread bgThread;
    private Handler bg;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final MultiFormatReader reader = new MultiFormatReader();
    private boolean needAutoFocus = false;

    private final Runnable focusTick = new Runnable() {
        @Override
        public void run() {
            try {
                if (camera != null && needAutoFocus) {
                    camera.autoFocus(null);
                }
            } catch (Exception ignored) {
            }
            ui.postDelayed(this, 2000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Map<DecodeHintType, Object> hints = new EnumMap<DecodeHintType, Object>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(BarcodeFormat.QR_CODE));
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        reader.setHints(hints);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        sv = new SurfaceView(this);
        sv.getHolder().addCallback(this);
        root.addView(sv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        TextView hint = new TextView(this);
        hint.setText("Ebeveyn telefonundaki QR kodu kameraya göster");
        hint.setTextColor(Color.WHITE);
        hint.setTextSize(16);
        hint.setGravity(Gravity.CENTER);
        hint.setBackgroundColor(0xAA000000);
        hint.setPadding(40, 30, 40, 30);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        hlp.gravity = Gravity.TOP;
        root.addView(hint, hlp);

        Button cancel = new Button(this);
        cancel.setText("İptal");
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setResult(RESULT_CANCELED);
                finish();
            }
        });
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        clp.bottomMargin = 80;
        root.addView(cancel, clp);

        setContentView(root);

        bgThread = new HandlerThread("qr-decode");
        bgThread.start();
        bg = new Handler(bgThread.getLooper());

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAM);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_CAM) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (surfaceReady) openCamera();
        } else {
            Toast.makeText(this, "Kamera izni verilmedi. Kodu elle yazabilirsin.", Toast.LENGTH_LONG).show();
            setResult(RESULT_CANCELED);
            finish();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (surfaceReady) openCamera();
        ui.postDelayed(focusTick, 2000);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(focusTick);
        closeCamera();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        closeCamera();
        if (bgThread != null) bgThread.quitSafely();
        super.onDestroy();
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        openCamera();
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        closeCamera();
    }

    private void openCamera() {
        if (camera != null || done) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        try {
            int backId = -1;
            Camera.CameraInfo info = new Camera.CameraInfo();
            for (int i = 0; i < Camera.getNumberOfCameras(); i++) {
                Camera.getCameraInfo(i, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) {
                    backId = i;
                    break;
                }
            }
            if (backId < 0 && Camera.getNumberOfCameras() > 0) backId = 0;
            if (backId < 0) throw new Exception("kamera yok");
            Camera.getCameraInfo(backId, info);
            camera = Camera.open(backId);

            Camera.Parameters p = camera.getParameters();
            Camera.Size best = null;
            List<Camera.Size> sizes = p.getSupportedPreviewSizes();
            if (sizes != null) {
                for (Camera.Size s : sizes) {
                    // 720p civarı: hem net hem çözmesi hızlı
                    if (best == null || Math.abs(s.width * s.height - 1280 * 720)
                            < Math.abs(best.width * best.height - 1280 * 720)) {
                        best = s;
                    }
                }
            }
            if (best != null) p.setPreviewSize(best.width, best.height);
            List<String> fm = p.getSupportedFocusModes();
            needAutoFocus = false;
            if (fm != null && fm.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            } else if (fm != null && fm.contains(Camera.Parameters.FOCUS_MODE_AUTO)) {
                p.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
                needAutoFocus = true;
            }
            try {
                camera.setParameters(p);
            } catch (Exception e) {
                // bazı cihazlar odak modunu reddeder; varsayılan ayarlarla devam
            }
            Camera.Size ps = camera.getParameters().getPreviewSize();
            pw = ps.width;
            ph = ps.height;

            int rotation = getWindowManager().getDefaultDisplay().getRotation();
            int degrees = 0;
            if (rotation == Surface.ROTATION_90) degrees = 90;
            else if (rotation == Surface.ROTATION_180) degrees = 180;
            else if (rotation == Surface.ROTATION_270) degrees = 270;
            int result = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT
                    ? (360 - (info.orientation + degrees) % 360) % 360
                    : (info.orientation - degrees + 360) % 360;
            camera.setDisplayOrientation(result);

            camera.setPreviewDisplay(sv.getHolder());
            camera.setPreviewCallback(this);
            camera.startPreview();
        } catch (Exception e) {
            closeCamera();
            Toast.makeText(this, "Kamera açılamadı: " + e.getMessage() + "\nKodu elle yazabilirsin.",
                    Toast.LENGTH_LONG).show();
            setResult(RESULT_CANCELED);
            finish();
        }
    }

    private void closeCamera() {
        Camera c = camera;
        camera = null;
        if (c == null) return;
        try {
            c.setPreviewCallback(null);
        } catch (Exception ignored) {
        }
        try {
            c.stopPreview();
        } catch (Exception ignored) {
        }
        try {
            c.release();
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onPreviewFrame(final byte[] data, Camera cam) {
        if (done || decoding || data == null) return;
        decoding = true;
        final int w = pw, h = ph;
        bg.post(new Runnable() {
            @Override
            public void run() {
                try {
                    PlanarYUVLuminanceSource src = new PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false);
                    Result r = reader.decodeWithState(new BinaryBitmap(new HybridBinarizer(src)));
                    final String text = r.getText();
                    if (text != null && !text.isEmpty() && !done) {
                        done = true;
                        ui.post(new Runnable() {
                            @Override
                            public void run() {
                                Intent out = new Intent();
                                out.putExtra(EXTRA_RESULT, text);
                                setResult(RESULT_OK, out);
                                finish();
                            }
                        });
                    }
                } catch (Exception ignored) {
                    // bu karede QR yok, sıradakini dene
                } finally {
                    reader.reset();
                    decoding = false;
                }
            }
        });
    }
}
