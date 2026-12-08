package com.aile.ekran;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

/** Tailscale uygulamasıyla ilgili yardımcılar: kurulu mu, aç/kur, authkey ile sessizce ağa katıl. */
class TailscaleHelper {
    static final String PKG = "com.tailscale.ipn";

    static boolean isInstalled(Context c) {
        return c.getPackageManager().getLaunchIntentForPackage(PKG) != null;
    }

    /** Kuruluysa açar, değilse Play Store'a (yoksa tarayıcıya) yönlendirir. */
    static void openOrInstall(Context c) {
        Intent launch = c.getPackageManager().getLaunchIntentForPackage(PKG);
        if (launch != null) {
            if (!(c instanceof android.app.Activity)) launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(launch);
            return;
        }
        try {
            Intent market = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + PKG));
            if (!(c instanceof android.app.Activity)) market.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(market);
        } catch (Exception e) {
            Intent web = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=" + PKG));
            if (!(c instanceof android.app.Activity)) web.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(web);
        }
    }

    private static volatile long lastConnect = 0;

    /**
     * Tailscale kapanmışsa (telefon pil tasarrufu için öldürmüşse) yeniden bağlanmasını ister.
     * Tailscale'in kendi uygulamasında Tasker/otomasyon için bulunan CONNECT_VPN yayınını kullanır;
     * VPN izni daha önce bir kere verildiği için ekrana bir şey sormadan bağlanır. Dakikada en fazla
     * bir kez dener; Tailscale zaten bağlıysa hiçbir şey yapmaz.
     */
    static void ensureConnected(Context c) {
        try {
            android.content.SharedPreferences sp =
                    c.getApplicationContext().getSharedPreferences("ts", Context.MODE_PRIVATE);
            if (!Pairing.tailscaleIps().isEmpty()) {
                // Bu telefonda Tailscale kurulu ve giriş yapılmış: ileride kapanırsa geri açmaya değer.
                if (!sp.getBoolean("seen", false)) sp.edit().putBoolean("seen", true).apply();
                return;
            }
            // Hiç bağlanmamış (giriş yapılmamış) Tailscale'i dürtmek boşuna bildirim çıkarır.
            if (!sp.getBoolean("seen", false)) return;
            if (!isInstalled(c)) return;
            long now = System.currentTimeMillis();
            if (now - lastConnect < 60000) return;
            lastConnect = now;
            Intent i = new Intent("com.tailscale.ipn.CONNECT_VPN");
            i.setClassName(PKG, "com.tailscale.ipn.IPNReceiver");
            i.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            c.sendBroadcast(i);
        } catch (Exception ignored) {
        }
    }

    /**
     * Tailscale'in resmi olmayan ama kendi kodunda bulunan INIT_WITH_AUTHKEY broadcast'ini dener;
     * böyle bir cihaz zaten Tailscale hesabına girmeden, elle "oturum aç" yapmadan ağa katılabilir.
     * Tailscale bu yayını üçüncü taraf uygulamalara kapatmış olabilir (güvenlik için) — o yüzden bu
     * tamamen "iyi niyetli deneme": başarısız olursa sessizce yutulur, hiçbir hata göstermez.
     * @return gerçekten gönderilip gönderilmediği (ağa katılımın başarılı olduğu anlamına gelmez).
     */
    static boolean tryJoinWithAuthKey(Context c, String authKey) {
        if (authKey == null || authKey.trim().isEmpty()) return false;
        try {
            Intent i = new Intent("com.tailscale.ipn.INIT_WITH_AUTHKEY");
            i.setClassName(PKG, "com.tailscale.ipn.IPNReceiver");
            i.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            i.putExtra("authkey", authKey.trim());
            c.sendBroadcast(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
