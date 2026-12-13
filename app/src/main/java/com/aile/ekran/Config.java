package com.aile.ekran;

import android.content.Context;
import android.content.SharedPreferences;

/** Ayarlar: sunucu adresi, ortak anahtar, mod (child / parent). */
class Config {
    /** Ebeveyn telefonunda yerleşik sunucu kullanılıyorsa adres budur. */
    static final String LOCAL = "http://127.0.0.1:8080";

    static boolean usesLocalRelay(Context c) {
        return "parent".equals(mode(c)) && LOCAL.equals(server(c));
    }

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    static String server(Context c) {
        String s = p(c).getString("server", "").trim();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    static String key(Context c) {
        return p(c).getString("key", "");
    }

    /** "child", "parent" ya da "" */
    static String mode(Context c) {
        return p(c).getString("mode", "");
    }

    static void save(Context c, String server, String key, String mode) {
        p(c).edit().putString("server", server).putString("key", key).putString("mode", mode).apply();
    }

    /** Şu ana kadar sunucuya gönderilmiş en büyük arama kaydı _ID'si (tekrar göndermemek için). */
    static long lastCallId(Context c) {
        return p(c).getLong("last_call_id", 0);
    }

    static void setLastCallId(Context c, long id) {
        p(c).edit().putLong("last_call_id", id).apply();
    }

    /** Ebeveynin Tailscale panelinden aldığı, QR'a gömülecek tek seferlik erişim kodu (authkey). */
    static String tsAuthKey(Context c) {
        return p(c).getString("ts_authkey", "");
    }

    static void setTsAuthKey(Context c, String key) {
        p(c).edit().putString("ts_authkey", key).apply();
    }

    /** QR'dan okunup Tailscale henüz kurulu olmadığı için uygulanamamış, kurulum sonrası uygulanacak kod. */
    static String pendingTsAuthKey(Context c) {
        return p(c).getString("pending_ts_authkey", "");
    }

    static void setPendingTsAuthKey(Context c, String key) {
        p(c).edit().putString("pending_ts_authkey", key).apply();
    }

    /** Bu telefonun adı (birden fazla çocuk telefonunu ayırt etmek için). Hiç ayarlanmadıysa
     * telefonun modeli (örn. "SM-A525F") kullanılır, boş kalmaz. */
    static String deviceName(Context c) {
        String n = p(c).getString("device_name", "").trim();
        if (!n.isEmpty()) return n;
        String model = android.os.Build.MODEL;
        return (model == null || model.trim().isEmpty()) ? "Telefon" : model.trim();
    }

    /** Kullanıcının verdiği isim (hiç verilmediyse boş; model adına düşmez). */
    static String savedDeviceName(Context c) {
        return p(c).getString("device_name", "").trim();
    }

    static void setDeviceName(Context c, String name) {
        p(c).edit().putString("device_name", name == null ? "" : name.trim()).apply();
    }

    /** Zorunlu paylaşım modu: ekran paylaşımı kapalıyken tabletin kullanımını tam ekran engelle. */
    /** Ebeveyn PIN'i (cocuk telefonunda durdurma / yeniden eslestirme / sifirlama icin sorulur). */
    static String parentPin(Context c) {
        return p(c).getString("parent_pin", "");
    }

    static void setParentPin(Context c, String pin) {
        p(c).edit().putString("parent_pin", pin).apply();
    }

    static boolean forceShare(Context c) {
        return p(c).getBoolean("force_share", false);
    }

    static void setForceShare(Context c, boolean on) {
        p(c).edit().putBoolean("force_share", on).apply();
    }

    /** Servisin hala canli oldugunu gosteren son "nabiz" zamani (bekci icin). */
    static long heartbeat(Context c, String name) {
        return p(c).getLong("hb_" + name, 0);
    }

    static void setHeartbeat(Context c, String name) {
        p(c).edit().putLong("hb_" + name, System.currentTimeMillis()).apply();
    }
}
