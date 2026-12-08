package com.aile.ekran;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * Sunucuyla konuşan küçük HTTP yardımcıları. Ana thread'den ÇAĞIRMAYIN.
 *
 * Çocuk telefonunda iki yol var: eşleştirmede girilen adres (genelde Tailscale) ve ev Wi-Fi'ında
 * otomatik bulunan adres (Lan). Biri çalışmazsa diğeri denenir; en son çalışan yol önce kullanılır.
 * Böylece Tailscale kapansa bile evdeyken bağlantı kopmaz.
 */
class Net {

    /** Sunucuya ulaşıldı ama hata kodu döndü (401 = anahtar yanlış vb.). Başka yol denemeye gerek yok. */
    static class HttpError extends IOException {
        final int code;

        HttpError(int code) {
            super("HTTP " + code);
            this.code = code;
        }
    }

    private static volatile String active = null;

    static List<String> bases(Context c) {
        ArrayList<String> out = new ArrayList<String>();
        String main = Config.server(c);
        String lan = "child".equals(Config.mode(c)) ? Lan.server(c) : "";
        String a = active;
        if (a != null && (a.equals(main) || a.equals(lan))) out.add(a);
        if (!main.isEmpty() && !out.contains(main)) out.add(main);
        if (!lan.isEmpty() && !out.contains(lan)) out.add(lan);
        if (out.isEmpty()) out.add(main);
        return out;
    }

    /** Şu an hangi yoldan bağlı: true = ev Wi-Fi'ı (Lan), false = eşleştirme adresi. */
    static boolean viaLan(Context c) {
        String a = active;
        return a != null && !a.equals(Config.server(c)) && a.equals(Lan.server(c));
    }

    private static HttpURLConnection openAt(Context c, String base, String path, String method,
                                            int readTimeoutMs, int connectTimeoutMs) throws IOException {
        URL u = new URL(base + path);
        HttpURLConnection h = (HttpURLConnection) u.openConnection();
        h.setRequestMethod(method);
        h.setConnectTimeout(connectTimeoutMs);
        h.setReadTimeout(readTimeoutMs);
        h.setRequestProperty("X-Key", Config.key(c));
        try {
            h.setRequestProperty("X-Device", java.net.URLEncoder.encode(Config.deviceName(c), "UTF-8"));
        } catch (Exception ignored) {
        }
        return h;
    }

    /** Akış için tek bağlantı (ebeveyn tarafında izleme ekranı kullanır): en son çalışan yol. */
    static HttpURLConnection open(Context c, String path, String method, int readTimeoutMs) throws IOException {
        return openAt(c, bases(c).get(0), path, method, readTimeoutMs, 6000);
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
        }
        in.close();
        return bos.toByteArray();
    }

    private static void onAllFailed(Context c) {
        // Bütün yollar başarısız: Tailscale kapanmışsa geri açmayı, evdeysek ebeveyni Wi-Fi'da aramayı dene.
        TailscaleHelper.ensureConnected(c);
        Lan.kick(c);
    }

    static String get(Context c, String path, int timeoutMs) throws IOException {
        List<String> bs = bases(c);
        IOException last = null;
        for (String base : bs) {
            HttpURLConnection h = null;
            try {
                h = openAt(c, base, path, "GET", timeoutMs, bs.size() > 1 ? 4000 : 6000);
                int code = h.getResponseCode();
                active = base;
                if (code != 200) throw new HttpError(code);
                return new String(readAll(h.getInputStream()), "UTF-8");
            } catch (HttpError e) {
                throw e;
            } catch (IOException e) {
                last = e;
            } finally {
                if (h != null) h.disconnect();
            }
        }
        onAllFailed(c);
        throw last != null ? last : new IOException("adres yok");
    }

    static void post(Context c, String path, String contentType, byte[] body) throws IOException {
        List<String> bs = bases(c);
        IOException last = null;
        for (String base : bs) {
            HttpURLConnection h = null;
            try {
                h = openAt(c, base, path, "POST", 10000, bs.size() > 1 ? 4000 : 6000);
                h.setDoOutput(true);
                h.setRequestProperty("Content-Type", contentType);
                h.setFixedLengthStreamingMode(body.length);
                OutputStream os = h.getOutputStream();
                os.write(body);
                os.close();
                int code = h.getResponseCode();
                active = base;
                if (code != 200) throw new HttpError(code);
                readAll(h.getInputStream());
                return;
            } catch (HttpError e) {
                throw e;
            } catch (IOException e) {
                last = e;
            } finally {
                if (h != null) h.disconnect();
            }
        }
        onAllFailed(c);
        throw last != null ? last : new IOException("adres yok");
    }
}
