package com.aile.ekran;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * KeepAlive alarmi her tetiklendiginde calisir: once bir sonraki alarmi kurar (zincir halinde
 * devam etsin diye), sonra servislerin nabzini kontrol edip gerekirse yeniden baslatir ve
 * Tailscale'e (varsa kayitli erisim koduyla) sessizce yeniden katilmayi dener.
 */
public class KeepAliveReceiver extends BroadcastReceiver {
    /** Bu sureden uzun suredir nabiz gelmemisse servis sureci olmus sayilir. */
    private static final long STALE_MS = 3 * 60 * 1000; // 3 dakika

    @Override
    public void onReceive(Context c, Intent intent) {
        // Zinciri devam ettir: bu alarm tek seferlik, bir dahaki sefer icin hemen yenisini kur.
        KeepAlive.schedule(c);

        // Son Uygulamalar'dan kaydırılıp atıldığında gelen zorunlu yeniden başlatma: nabız taze olsa
        // bile servisi geri getir.
        boolean force = intent != null && intent.getBooleanExtra("force", false);

        try {
            String mode = Config.mode(c);
            long now = System.currentTimeMillis();

            if ("child".equals(mode)) {
                long hb = Config.heartbeat(c, "unlock");
                if (force || (hb != 0 && now - hb > STALE_MS)) {
                    c.startForegroundService(new Intent(c, UnlockService.class));
                }
                if (Pairing.tailscaleIps().isEmpty()) {
                    // Tailscale kapalı: önce bağlanmasını iste, hiç giriş yapılmamışsa erişim koduyla katılmayı dene
                    TailscaleHelper.ensureConnected(c);
                    String key = Config.tsAuthKey(c);
                    if (!key.isEmpty()) TailscaleHelper.tryJoinWithAuthKey(c, key);
                    Lan.kick(c);
                }
            } else if (Config.usesLocalRelay(c)) {
                long hb = Config.heartbeat(c, "relay");
                if (force || (hb != 0 && now - hb > STALE_MS)) {
                    c.startForegroundService(new Intent(c, RelayService.class));
                }
                TailscaleHelper.ensureConnected(c);
            }
        } catch (Exception ignored) {
            // bekci kendi hata vermemeli; bir sonraki tetiklemede tekrar dener
        }
    }
}
