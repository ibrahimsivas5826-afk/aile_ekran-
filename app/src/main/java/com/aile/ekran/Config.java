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
        SharedPreferences.Editor e = p(c).edit();
        // Mod değişirse (baştan kur / çocuk <-> ebeveyn) eski PIN'ler de silinir.
        if (!mode.equals(mode(c))) {
            e.remove("pin_sync").remove("parent_pin").putInt("pin_fails", 0).putLong("pin_lock_until", 0);
        }
        e.putString("server", server).putString("key", key).putString("mode", mode).apply();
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

    // ---------------------------------------------------------------- Ebeveyn PIN'i
    // PIN sadece EBEVEYN telefonunda belirlenir. Ebeveyn telefonu PIN'in tuzlu özetini (salt:hash) çocuk
    // telefonlarına her "buradayım" sinyalinin (/ping) cevabında yollar; çocuk telefonu sadece özeti saklar.
    // Böylece PIN'i her çocuk telefonunda tek tek girmek gerekmez; sonradan değişince de hepsine kendiliğinden gider.

    /** Ebeveyn telefonunda: ebeveynin yazdığı PIN (göstermek için; çocuk telefonuna ASLA gitmez). */
    static String parentPin(Context c) {
        return p(c).getString("parent_pin", "");
    }

    /** Ebeveyn telefonunda PIN'i belirler; boş verilirse PIN kaldırılır (çocuk telefonlarında da kalkar). */
    static void setParentPin(Context c, String pin) {
        SharedPreferences.Editor e = p(c).edit();
        if (pin == null || pin.isEmpty()) {
            e.remove("parent_pin").remove("pin_sync");
        } else {
            byte[] salt = new byte[16];
            new java.security.SecureRandom().nextBytes(salt);
            e.putString("parent_pin", pin).putString("pin_sync", hex(salt) + ":" + hex(hashPin(pin, salt)));
        }
        e.putInt("pin_fails", 0).putLong("pin_lock_until", 0).apply();
    }

    /** Bu telefondaki PIN özeti: ebeveynde kendi belirlediği, çocukta ebeveynden gelen. Yoksa "". */
    static String pinSync(Context c) {
        return p(c).getString("pin_sync", "");
    }

    static void setPinSync(Context c, String v) {
        SharedPreferences.Editor e = p(c).edit();
        if (v == null || v.isEmpty()) e.remove("pin_sync");
        else e.putString("pin_sync", v);
        e.apply();
    }

    static boolean hasPin(Context c) {
        return !pinSync(c).isEmpty();
    }

    /** PIN özetinin kısa etiketi: çocuk bunu ping'de yollar, ebeveyn "PIN o telefona ulaştı mı" diye bakar. */
    static String pinTag(Context c) {
        String s = pinSync(c);
        int i = s.indexOf(':');
        return (i < 0 || s.length() < i + 9) ? "-" : s.substring(i + 1, i + 9);
    }

    /** Ebeveyn sunucusunun /ping cevabından ("ok\npin=salt:hash") PIN özetini alır. Çocuk telefonunda çalışır. */
    static void applyPingReply(Context c, String body) {
        if (body == null || !"child".equals(mode(c))) return;
        for (String line : body.split("\n")) {
            if (!line.startsWith("pin=")) continue;
            String v = line.substring(4).trim();
            if (v.isEmpty() || v.matches("[0-9a-f]{32}:[0-9a-f]{64}")) {
                if (!v.equals(pinSync(c))) setPinSync(c, v);
            }
            return;
        }
        // eski ebeveyn uygulaması ("ok" tek başına): PIN'e dokunma
    }

    /** Art arda 5 yanlış denemeden sonra kilit kalan saniye (0 = kilitli değil). */
    static long pinLockLeftSec(Context c) {
        long left = p(c).getLong("pin_lock_until", 0) - System.currentTimeMillis();
        if (left > 5 * 60 * 1000L) left = 5 * 60 * 1000L; // saat geriye alınarak uzatılmış kilit
        return left > 0 ? (left + 999) / 1000 : 0;
    }

    /** PIN doğru mu? Yanlışlarda sayaç tutar; 5 yanlıştan sonra 5 dakika denemeye izin vermez. */
    static boolean tryPin(Context c, String entered) {
        String sync = pinSync(c);
        if (sync.isEmpty()) return true;
        if (pinLockLeftSec(c) > 0) return false;
        boolean ok = false;
        try {
            int i = sync.indexOf(':');
            byte[] salt = unhex(sync.substring(0, i));
            byte[] want = unhex(sync.substring(i + 1));
            byte[] got = hashPin(entered == null ? "" : entered.trim(), salt);
            ok = java.security.MessageDigest.isEqual(want, got);
        } catch (Exception ignored) {
        }
        SharedPreferences.Editor e = p(c).edit();
        if (ok) {
            e.putInt("pin_fails", 0);
        } else {
            int n = p(c).getInt("pin_fails", 0) + 1;
            if (n >= 5) {
                e.putInt("pin_fails", 0).putLong("pin_lock_until", System.currentTimeMillis() + 5 * 60 * 1000L);
            } else {
                e.putInt("pin_fails", n);
            }
        }
        e.apply();
        return ok;
    }

    /** Eski sürümde (3.0) çocuk telefonunda yerel girilmiş düz PIN'i siler: artık PIN ebeveynden gelir. */
    static void dropLegacyChildPin(Context c) {
        if ("child".equals(mode(c)) && p(c).contains("parent_pin")) p(c).edit().remove("parent_pin").apply();
    }

    private static byte[] hashPin(String pin, byte[] salt) {
        try {
            javax.crypto.SecretKeyFactory f = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return f.generateSecret(new javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, 20000, 256)).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    private static byte[] unhex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    /** Zorunlu paylaşım modu: ekran paylaşımı kapalıyken tabletin kullanımını tam ekran engelle. */
    static boolean forceShare(Context c) {
        return p(c).getBoolean("force_share2", true);
    }

    static void setForceShare(Context c, boolean on) {
        p(c).edit().putBoolean("force_share2", on).apply();
    }

    /** Servisin hala canli oldugunu gosteren son "nabiz" zamani (bekci icin). */
    static long heartbeat(Context c, String name) {
        return p(c).getLong("hb_" + name, 0);
    }

    static void setHeartbeat(Context c, String name) {
        p(c).edit().putLong("hb_" + name, System.currentTimeMillis()).apply();
    }
}
