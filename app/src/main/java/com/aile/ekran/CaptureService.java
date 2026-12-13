package com.aile.ekran;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Display;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Çocuk telefonunda ekranı yakalar (kullanıcının verdiği MediaProjection izniyle).
 * Sunucu "ebeveyn izliyor" derse JPEG kareleri gönderir, aksi halde sadece bekler.
 * Android bu sırada ekranda kalıcı bir "ekran kaydediliyor" göstergesi gösterir.
 */
public class CaptureService extends Service {
    static final String EXTRA_CODE = "code";
    static final String EXTRA_DATA = "data";
    static volatile boolean running = false;
    /** Kullanıcı "durdur"a bastı mı? Hayırsa (Android kilitte otomatik kapattıysa) yeniden başlat uyarısı çıkar. */
    static volatile boolean userStopped = false;

    private static final int MIN_SIDE = 432;     // yayın çözünürlüğünün kısa kenarı
    private static final int JPEG_QUALITY = 55;
    private static final long FRAME_GAP_MS = 250; // izlenirken en fazla ~4 kare/sn

    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private android.os.PowerManager.WakeLock wakeLock;
    private android.view.View keepOnView;
    private android.view.WindowManager wm;
    private HandlerThread thread;
    private Handler handler;
    private final Object lock = new Object();
    private volatile boolean watching = false;
    private volatile boolean alive = false;
    private volatile long lastSent = 0;
    private Bitmap lastBmp;
    private long lastGrab = 0;
    private int curW, curH, dpi;
    private long startedAt = 0;
    private final ExecutorService uploader = Executors.newSingleThreadExecutor();
    private final AtomicBoolean busy = new AtomicBoolean(false);

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || !intent.hasExtra(EXTRA_DATA)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (alive) return START_NOT_STICKY;

        // Kilit servisiyle (id=1) AYNI bildirim kimliğini kullanıyoruz: telefonda tek bildirim görünsün,
        // iki ayrı bildirim yerine. Bu servis durunca onDestroy() altta yatan bildirimi geri yükler.
        Notification n = Util.notif(this, "Dartex Aile Ekranı: ekran paylaşılıyor");
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, n);
        }

        try {
            int code = intent.getIntExtra(EXTRA_CODE, 0);
            Intent data = intent.getParcelableExtra(EXTRA_DATA);
            thread = new HandlerThread("capture");
            thread.start();
            handler = new Handler(thread.getLooper());

            MediaProjectionManager mpm =
                    (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            projection = mpm.getMediaProjection(code, data);
            projection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    // Android paylasimi kendisi kapatti (kilit, ekran kapanmasi, sistem vb.): nedenini kaydet.
                    if (!userStopped) reportStop("sistem kapatti");
                    stopSelf();
                }
            }, handler);

            alive = true;
            running = true;
            userStopped = false;
            startedAt = SystemClock.elapsedRealtime();
            acquireScreenLock();
            setupDisplay();
            new Thread(this::pollLoop, "poll").start();
        } catch (Exception e) {
            reportStop("baslatilamadi: " + e.getClass().getSimpleName() + " " + e.getMessage());
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    /**
     * Paylasim kapandiginda o anki durumu (ekran acik mi, kilitli mi, kac sn calisti, pil, Android surumu)
     * kisa bir yaziya cevirip ebeveyn telefonuna gonderir; boylece "neden kapaniyor" tahmin edilmez, gorulur.
     */
    private void reportStop(final String why) {
        try {
            long secs = startedAt == 0 ? 0 : (SystemClock.elapsedRealtime() - startedAt) / 1000;
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            android.app.KeyguardManager km = (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            Intent bi = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int level = -1;
            boolean charging = false;
            if (bi != null) {
                int l = bi.getIntExtra("level", -1), sc = bi.getIntExtra("scale", 100);
                if (l >= 0 && sc > 0) level = l * 100 / sc;
                int st = bi.getIntExtra("status", -1);
                charging = st == 2 || st == 5;
            }
            final String txt = why
                    + " | " + secs + " sn sonra"
                    + " | ekran " + (pm != null && pm.isInteractive() ? "ACIK" : "KAPALI")
                    + " | kilit " + (km != null && km.isKeyguardLocked() ? "EVET" : "hayir")
                    + " | pil %" + level + (charging ? " sarjda" : "")
                    + (pm != null && pm.isPowerSaveMode() ? " | pil tasarrufu ACIK" : "")
                    + " | Android " + Build.VERSION.SDK_INT;
            getSharedPreferences("stoplog", MODE_PRIVATE).edit()
                    .putString("why", txt).putLong("at", System.currentTimeMillis()).apply();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Net.get(CaptureService.this, "/ping?why="
                                + java.net.URLEncoder.encode(txt, "UTF-8"), 6000);
                    } catch (Exception ignored) {
                    }
                }
            }, "stopreport").start();
        } catch (Exception ignored) {
        }
    }

    private int[] targetSize() {
        DisplayManager dm = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
        DisplayMetrics m = new DisplayMetrics();
        d.getRealMetrics(m);
        float s = (float) MIN_SIDE / Math.min(m.widthPixels, m.heightPixels);
        if (s > 1f) s = 1f;
        return new int[]{
                Math.max(2, Math.round(m.widthPixels * s)),
                Math.max(2, Math.round(m.heightPixels * s)),
                m.densityDpi};
    }

    private void setupDisplay() {
        int[] sz = targetSize();
        synchronized (lock) {
            curW = sz[0];
            curH = sz[1];
            dpi = sz[2];
            lastBmp = null; // eski boyuttaki kare bir daha gonderilmesin
            ImageReader old = reader;
            reader = ImageReader.newInstance(curW, curH, PixelFormat.RGBA_8888, 2);
            reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override
                public void onImageAvailable(ImageReader r) {
                    onImage(r);
                }
            }, handler);
            if (display == null) {
                display = projection.createVirtualDisplay("aile", curW, curH, dpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, handler);
            } else {
                // Sira onemli: once eski yuzeyi birak, sonra boyutu degistir, en son yeni yuzeyi bagla.
                // Aksi halde bazi telefonlarda goruntu eski boyutta, kosede kucuk bir serit olarak cizilir.
                try {
                    display.setSurface(null);
                } catch (Exception ignored) {
                }
                display.resize(curW, curH, dpi);
                display.setSurface(reader.getSurface());
            }
            if (old != null) old.close();
        }
    }

    private void onImage(ImageReader r) {
        Image img = null;
        try {
            img = r.acquireLatestImage();
            if (img == null) return;
            // Boyut degisiminden kalan, su anki yayin boyutuna uymayan kareyi at (bozuk serit/siyah ekran olmasin).
            if (img.getWidth() != curW || img.getHeight() != curH) return;
            long now = SystemClock.elapsedRealtime();
            long gap = watching ? FRAME_GAP_MS : 1000;
            if (now - lastGrab < gap) return;
            lastGrab = now;

            Image.Plane p = img.getPlanes()[0];
            int bw = p.getRowStride() / p.getPixelStride();
            Bitmap full = Bitmap.createBitmap(bw, img.getHeight(), Bitmap.Config.ARGB_8888);
            full.copyPixelsFromBuffer(p.getBuffer());
            Bitmap bmp = full;
            if (bw != img.getWidth()) {
                bmp = Bitmap.createBitmap(full, 0, 0, img.getWidth(), img.getHeight());
                full.recycle();
            }
            synchronized (lock) {
                lastBmp = bmp;
            }
            if (watching) sendBitmap(bmp);
        } catch (Exception ignored) {
            // okuyucu kapanmış olabilir (ekran döndürme vb.)
        } finally {
            if (img != null) img.close();
        }
    }

    private void sendBitmap(final Bitmap bmp) {
        if (!busy.compareAndSet(false, true)) return;
        lastSent = SystemClock.elapsedRealtime();
        uploader.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, bos);
                    Net.post(CaptureService.this, "/frame", "image/jpeg", bos.toByteArray());
                } catch (Exception ignored) {
                } finally {
                    busy.set(false);
                }
            }
        });
    }

    /** Sunucudan "ebeveyn izliyor mu?" bilgisini sorar; izleniyorsa durgun ekranda da kalp atışı kare gönderir. */
    private void pollLoop() {
        while (alive) {
            try {
                String r = Net.get(this, "/cmd", 6000).trim();
                boolean w = "1".equals(r);
                boolean started = w && !watching;
                watching = w;
                if (watching) {
                    Bitmap b;
                    synchronized (lock) {
                        b = lastBmp;
                    }
                    if (b != null && (started || SystemClock.elapsedRealtime() - lastSent > 2000)) {
                        sendBitmap(b);
                    }
                }
            } catch (Exception e) {
                watching = false;
            }
            try {
                int[] sz = targetSize();
                if (sz[0] != curW || sz[1] != curH) setupDisplay();
            } catch (Exception ignored) {
            }
            try {
                Thread.sleep(watching ? 1000 : 2000);
            } catch (InterruptedException ie) {
                break;
            }
        }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // Ekran dondu / katlandi / boyut degisti: olculer oturunca (kisa bir bekleme) yayin boyutunu yenile.
        if (handler == null) return;
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!alive) return;
                    int[] sz = targetSize();
                    if (sz[0] != curW || sz[1] != curH) setupDisplay();
                } catch (Exception ignored) {
                }
            }
        }, 400);
    }

    @Override
    public void onDestroy() {
        alive = false;
        running = false;
        releaseScreenLock();
        try {
            if (display != null) display.release();
        } catch (Exception ignored) {
        }
        try {
            if (reader != null) reader.close();
        } catch (Exception ignored) {
        }
        try {
            if (projection != null) projection.stop();
        } catch (Exception ignored) {
        }
        if (thread != null) thread.quitSafely();
        uploader.shutdownNow();
        // Paylaşılan bildirim (id=1) bu servis durunca sistemde otomatik kapanabilir; kilit servisi
        // hâlâ çalışıyorsa (çocuk modundaysak) onun bildirimini hemen geri koy ki bildirim kaybolmasın.
        try {
            if ("child".equals(Config.mode(this))) {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                nm.notify(1, Util.notif(this, "Dartex Aile Ekranı çalışıyor"));
                // Kullanıcı durdurmadıysa (Android telefon kilitlenince ekran paylaşımını kendisi kapatır),
                // tek dokunuşla yeniden başlatması için yüksek öncelikli bir uyarı göster.
                if (!userStopped) {
                    postRestartPrompt(nm);
                }
            }
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }

    /**
     * Ekran paylaşımı açıkken ekranı AÇIK tutar. Böylece ekran zaman aşımıyla kapanıp kilitlenmez;
     * Android 15+ ekran paylaşımını kilitte kapattığı için asıl "bir süre sonra kapanıyor" sorunu buydu.
     * Ekran görünür kalır (gizli bir şey yok), bedeli pildir — çocuğun telefonu şarjda tutulmalı.
     */
    private void acquireScreenLock() {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm == null) return;
            wakeLock = pm.newWakeLock(
                    android.os.PowerManager.SCREEN_DIM_WAKE_LOCK
                            | android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP
                            | android.os.PowerManager.ON_AFTER_RELEASE,
                    "dartex:ekran");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        } catch (Exception ignored) {
        }
        addKeepOnOverlay();
    }

    private void releaseScreenLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) {
        }
        wakeLock = null;
        removeKeepOnOverlay();
    }

    /**
     * Ekranı uyanık tutmanın markadan bağımsız, daha sağlam yolu: ekran paylaşımı sürerken görünmez
     * (1x1 piksel) bir katman eklenir ve "ekranı açık tut" bayrağı konur. Ekran paylaşımı aktifken
     * Android bu katman iznini (SYSTEM_ALERT_WINDOW) kendiliğinden verir, ayrı izin gerekmez. Ekran
     * uyumadığı için kilit devreye girmez; Android 15'in "kilitlenince paylaşımı kapat" kuralı tetiklenmez.
     * İzin verilmezse sessizce atlanır, wake lock yedek olarak kalır.
     */
    private void addKeepOnOverlay() {
        try {
            wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
            keepOnView = new android.view.View(this);
            keepOnView.setKeepScreenOn(true);
            android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                    1, 1,
                    android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                    android.graphics.PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            wm.addView(keepOnView, lp);
        } catch (Exception ignored) {
            keepOnView = null;
        }
    }

    private void removeKeepOnOverlay() {
        try {
            if (keepOnView != null && wm != null) wm.removeView(keepOnView);
        } catch (Exception ignored) {
        }
        keepOnView = null;
    }

    /** Ekran paylaşımı beklenmedik şekilde kapandığında, tek dokunuşla yeniden başlatan uyarı. */
    private void postRestartPrompt(NotificationManager nm) {
        try {
            String ch = "aile_uyari";
            if (nm.getNotificationChannel(ch) == null) {
                nm.createNotificationChannel(new android.app.NotificationChannel(
                        ch, "Ekran paylaşımı uyarısı", NotificationManager.IMPORTANCE_HIGH));
            }
            Intent i = new Intent(this, MainActivity.class);
            i.putExtra(MainActivity.EXTRA_RESTART_CAPTURE, true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(this, 7, i,
                    android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(this, ch)
                    .setSmallIcon(R.drawable.ic_app)
                    .setContentTitle("Ekran paylaşımı durdu")
                    .setContentText("Telefon kilitlenince kapandı. Yeniden başlatmak için dokun.")
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(2, n);
        } catch (Exception ignored) {
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
