package com.aile.ekran;

import android.app.Notification;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Çocuk telefonunda sürekli çalışır. Kilit açılınca (ACTION_USER_PRESENT)
 * sunucuya "unlock" olayı gönderir; sunucu da ebeveyne bildirim atar.
 * Ayrıca arama kaydını izler (CallWatcher) ve yeni aramaları anında gönderir.
 */
public class UnlockService extends Service {
    private static final long PING_INTERVAL_MS = 6000;

    private BroadcastReceiver receiver;
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private HandlerThread callThread;
    private CallWatcher callWatcher;
    private volatile boolean pinging = false;
    private Thread pingThread;

    // Servis gercekten calisiyor mu diye bekci (KeepAliveReceiver) buradan anlar: sureç olduyse
    // bu nabiz de durur, bekci servisi yeniden baslatir.
    private final Handler hbHandler = new Handler(Looper.getMainLooper());
    private final Runnable hbRunnable = new Runnable() {
        @Override
        public void run() {
            Config.setHeartbeat(UnlockService.this, "unlock");
            hbHandler.postDelayed(this, 60000);
        }
    };

    // Zorunlu paylaşım modu: paylaşım kapalıyken tam ekran engel göster.
    private android.view.View gateView;
    private android.view.WindowManager gateWm;
    private volatile boolean consentInProgress = false;
    /** Ebeveyn "Bunu aç"a bastı: paylaşım başlayana kadar çocuğun ekranında büyük "Ekran paylaş" durur. */
    static volatile boolean askShare = false;
    private boolean gateIsAsk = false;
    private boolean askNotified = false;
    private final Handler gateHandler = new Handler(Looper.getMainLooper());
    private final Runnable gateCheck = new Runnable() {
        @Override
        public void run() {
            try {
                updateGate();
            } catch (Exception ignored) {
            }
            gateHandler.postDelayed(this, 2000);
        }
    };

    private void updateGate() {
        boolean child = "child".equals(Config.mode(this));
        boolean ask = askShare && child && !CaptureService.running;
        if (!ask) askNotified = false;
        boolean canOverlay = android.provider.Settings.canDrawOverlays(this);
        boolean show = (Config.forceShare(this) || ask)
                && child
                && !CaptureService.running
                && !consentInProgress
                && canOverlay;
        if (show && gateView != null && gateIsAsk != ask) hideGate(); // engel <-> istek görünümü değişti
        if (show) showGate(ask);
        else hideGate();
        // Üstte-göster izni yoksa: tam ekran bildirim + sesli/yüksek öncelikli uyarı (bir kez)
        if (ask && !canOverlay && !consentInProgress && !askNotified) {
            askNotified = true;
            promptAsk();
        }
    }

    /** İzin yokken ebeveynin isteğini çocuğa ulaştırır: tam ekran niyetli yüksek öncelikli bildirim. */
    private void promptAsk() {
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            String ch = "aile_uyari";
            if (nm.getNotificationChannel(ch) == null) {
                nm.createNotificationChannel(new android.app.NotificationChannel(
                        ch, "Ekran paylaşımı uyarısı", android.app.NotificationManager.IMPORTANCE_HIGH));
            }
            Intent i = new Intent(this, MainActivity.class);
            i.putExtra(MainActivity.EXTRA_RESTART_CAPTURE, true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(this, 8, i,
                    android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(this, ch)
                    .setSmallIcon(R.drawable.ic_app)
                    .setContentTitle("Ekran paylaş")
                    .setContentText("Ebeveynin ekranını görmek istiyor. Dokun ve paylaşımı başlat.")
                    .setContentIntent(pi)
                    .setFullScreenIntent(pi, true)
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setAutoCancel(true)
                    .build();
            nm.notify(3, n);
        } catch (Exception ignored) {
        }
    }

    private void showGate(boolean ask) {
        if (gateView != null) return;
        gateIsAsk = ask;
        gateWm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (24 * d);
        android.widget.LinearLayout root = new android.widget.LinearLayout(this);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        root.setGravity(android.view.Gravity.CENTER);
        root.setBackgroundColor(0xFF0E1630);
        root.setPadding(pad, pad, pad, pad);
        root.setClickable(true);

        android.widget.TextView t = new android.widget.TextView(this);
        t.setText(ask
                ? "Ebeveynin ekranını görmek istiyor.\n\nAşağıdaki düğmeye bas, sonra çıkan pencerede \"Şimdi başlat\"a dokun."
                : "Ekran paylaşımı kapalı\n\nBu tableti kullanabilmek için ekran paylaşımını başlatman gerekiyor.");
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(ask ? 22 : 20);
        t.setGravity(android.view.Gravity.CENTER);
        root.addView(t);

        android.widget.Button b = new android.widget.Button(this);
        b.setText(ask ? "Ekran paylaş" : "Ekran paylaşımını başlat");
        b.setAllCaps(false);
        if (ask) {
            b.setTextSize(34);
            b.setTypeface(null, android.graphics.Typeface.BOLD);
            b.setTextColor(0xFFFFFFFF);
            b.setBackgroundColor(0xFF1E8E3E);
            b.setPadding(pad, pad * 2, pad, pad * 2);
        }
        b.setOnClickListener(v -> {
            consentInProgress = true;
            hideGate();
            Intent i = new Intent(this, MainActivity.class);
            i.putExtra(MainActivity.EXTRA_RESTART_CAPTURE, true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            try {
                startActivity(i);
            } catch (Exception ignored) {
            }
            // izin ekranına zaman tanı; onaylanmazsa engel geri gelir
            gateHandler.postDelayed(() -> consentInProgress = false, 20000);
        });
        android.widget.LinearLayout.LayoutParams blp = new android.widget.LinearLayout.LayoutParams(
                ask ? android.widget.LinearLayout.LayoutParams.MATCH_PARENT
                        : android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = pad;
        b.setLayoutParams(blp);
        root.addView(b);

        android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                android.view.WindowManager.LayoutParams.MATCH_PARENT,
                android.view.WindowManager.LayoutParams.MATCH_PARENT,
                android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                android.graphics.PixelFormat.OPAQUE);
        try {
            gateView = root;
            gateWm.addView(gateView, lp);
        } catch (Exception e) {
            gateView = null;
        }
    }

    private void hideGate() {
        try {
            if (gateView != null && gateWm != null) gateWm.removeView(gateView);
        } catch (Exception ignored) {
        }
        gateView = null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Notification n = Util.notif(this, "Dartex Aile Ekranı çalışıyor");
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, n);
        }
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                sendUnlock();
                // Kilit açıldığında ekran paylaşımı kapalıysa (güç tuşuyla kilitleyince Android kapatıyor),
                // tam bu anda "Ekranı başlat" uyarısı göster ki çocuk tek dokunuşla geri açsın.
                maybePromptCapture();
            }
        };
        registerReceiver(receiver, new IntentFilter(Intent.ACTION_USER_PRESENT));

        callThread = new HandlerThread("calllog");
        callThread.start();
        callWatcher = new CallWatcher(this, new Handler(callThread.getLooper()));
        callWatcher.start();

        hbHandler.post(hbRunnable);
        gateHandler.post(gateCheck);
        KeepAlive.schedule(this);

        // Ebeveyn telefonunda "bağlı" durumunun doğru görünmesi için: ekran paylaşımı kapalıyken
        // sunucuya başka HİÇBİR istek gitmiyordu, bu yüzden durum birkaç saniyede bir "bağlı değil"e
        // düşüp duruyordu. Artık bu servis ayakta olduğu sürece ~15 sn'de bir hafif bir "buradayım"
        // sinyali gönderiyor; internet/Tailscale o an erişilemese bile bir sonraki denemede kendini toparlar.
        pinging = true;
        pingThread = new Thread(this::pingLoop, "ping");
        pingThread.start();
    }

    private void pingLoop() {
        int n = 0;
        while (pinging) {
            // Tailscale kapandıysa geri aç (dakikada en fazla bir kez dener).
            TailscaleHelper.ensureConnected(this);
            // Birkaç dakikada bir ev Wi-Fi'ında ebeveyni ara: Tailscale kapansa bile evde bağlı kalsın.
            if (n++ % 50 == 0) Lan.kick(this);
            try {
                String reply = Net.get(this, "/ping?pv=" + Config.pinTag(this) + "&gate="
                        + (Config.forceShare(this) && android.provider.Settings.canDrawOverlays(this) ? "1" : "0"), 8000);
                Config.applyPingReply(this, reply);
                askShare = reply != null && reply.contains("\nask=1");
            } catch (Exception ignored) {
                // ulaşılamadı: Net kendisi diğer yolu (Wi-Fi / Tailscale) denedi; bir sonraki turda tekrar
            }
            try {
                Thread.sleep(PING_INTERVAL_MS);
            } catch (InterruptedException ie) {
                break;
            }
        }
    }

    /** Kilit açıldığında paylaşım kapalıysa, tek dokunuşla başlatan yüksek öncelikli bildirim. */
    private void maybePromptCapture() {
        try {
            if (!"child".equals(Config.mode(this))) return;
            if (CaptureService.running || CaptureService.userStopped) return;
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            String ch = "aile_uyari";
            if (nm.getNotificationChannel(ch) == null) {
                nm.createNotificationChannel(new android.app.NotificationChannel(
                        ch, "Ekran paylaşımı uyarısı", android.app.NotificationManager.IMPORTANCE_HIGH));
            }
            Intent i = new Intent(this, MainActivity.class);
            i.putExtra(MainActivity.EXTRA_RESTART_CAPTURE, true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(this, 7, i,
                    android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(this, ch)
                    .setSmallIcon(R.drawable.ic_app)
                    .setContentTitle("Ekran paylaşımı kapalı")
                    .setContentText("Ekranı yeniden paylaşmak için dokun.")
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(2, n);
        } catch (Exception ignored) {
        }
    }

    private void sendUnlock() {
        final long ts = System.currentTimeMillis();
        ex.execute(() -> {
            String body = "{\"type\":\"unlock\",\"ts\":" + ts + "}";
            for (int i = 0; i < 24; i++) { // ebeveyn telefonu geçici kapalıysa ~2 dk dener
                try {
                    Net.post(UnlockService.this, "/event", "application/json", body.getBytes("UTF-8"));
                    return;
                } catch (Exception e) {
                    try {
                        Thread.sleep(5000);
                    } catch (InterruptedException ie) {
                        return;
                    }
                }
            }
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // İzin sonradan verilmiş olabilir (ör. Ayarlar'dan dönüş); her başlatmada yeniden dene.
        if (callWatcher != null) callWatcher.start();
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Kullanıcı uygulamayı Son Uygulamalar'dan kaydırıp attı: servisi ~1,5 sn sonra geri başlat.
        try {
            KeepAlive.scheduleSoon(this, 1500);
        } catch (Exception ignored) {
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        hbHandler.removeCallbacks(hbRunnable);
        gateHandler.removeCallbacks(gateCheck);
        hideGate();
        pinging = false;
        if (pingThread != null) pingThread.interrupt();
        try {
            unregisterReceiver(receiver);
        } catch (Exception ignored) {
        }
        if (callWatcher != null) callWatcher.stop();
        if (callThread != null) callThread.quitSafely();
        ex.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
