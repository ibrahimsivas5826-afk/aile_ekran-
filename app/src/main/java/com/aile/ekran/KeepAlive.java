package com.aile.ekran;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

/**
 * "Bekci" alarm: telefon ne kadar Tailscale/servisleri korumaya alsa da (pil kisitlamasi,
 * otomatik baslatma, Son Uygulamalar'da kilitleme), bazi telefonlar (ozellikle MIUI) arka plan
 * sureclerini yine de zaman zaman oldurebiliyor. Bu da bagi tamamen koparan ana sebep.
 *
 * Bu sinif birkaç dakikada bir (servis olsa da olmasa da) sistemi uyandiran bir alarm kurar:
 * - Servis (UnlockService/RelayService) nabiz atmayi birakmissa (sureç olmusse) yeniden baslatir.
 * - Tailscale'e kayitli bir erisim kodumuz varsa, agi yeniden onaylamasi icin sessizce "katil"
 *   yayinini tekrar gonderir (Tailscale surecinin kendisi hayattaysa ve sadece baglanti durumu
 *   bozulmussa bu yeniden baglanmaya yardimci olabilir; hicbir sey degismiyorsa zararsizdir).
 *
 * Ozel bir izin gerektirmez (setAndAllowWhileIdle Android 6+'da tum uygulamalara acik).
 */
final class KeepAlive {
    private static final int REQ = 7001;
    private static final int REQ_SOON = 7002;
    private static final long INTERVAL_MS = 10 * 60 * 1000; // 10 dakika

    private KeepAlive() {
    }

    private static PendingIntent pendingIntent(Context c) {
        Intent i = new Intent(c, KeepAliveReceiver.class);
        return PendingIntent.getBroadcast(c, REQ, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Mod (child/parent) ayarlanmışsa bekçiyi kurar; ayarlanmamışsa bir şey yapmaz. */
    static void schedule(Context c) {
        if (Config.mode(c).isEmpty()) return;
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                    System.currentTimeMillis() + INTERVAL_MS, pendingIntent(c));
        } catch (Exception ignored) {
        }
    }

    /**
     * Çok kısa süre sonra (ör. uygulama Son Uygulamalar'dan kaydırılıp atıldığında) servisi
     * KOŞULSUZ yeniden başlatır. setExactAndAllowWhileIdle kullanır: bu, alarm tetiklenince
     * arka plandan ön plan servisi başlatma kısıtından muaftır (Android 12+). "force" ekstrası
     * nabız taze olsa bile yeniden başlatmayı zorlar.
     */
    static void scheduleSoon(Context c, long delayMs) {
        if (Config.mode(c).isEmpty()) return;
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent i = new Intent(c, KeepAliveReceiver.class);
            i.putExtra("force", true);
            PendingIntent pi = PendingIntent.getBroadcast(c, REQ_SOON, i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                    System.currentTimeMillis() + delayMs, pi);
        } catch (Exception ignored) {
        }
    }
}
