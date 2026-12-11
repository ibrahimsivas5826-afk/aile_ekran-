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
    private static final long PING_INTERVAL_MS = 15000;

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
            if (n++ % 20 == 0) Lan.kick(this);
            try {
                Net.get(this, "/ping", 8000);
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
    public void onDestroy() {
        hbHandler.removeCallbacks(hbRunnable);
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
