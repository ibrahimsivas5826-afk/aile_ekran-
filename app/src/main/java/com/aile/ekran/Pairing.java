package com.aile.ekran;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Eşleştirme kodu: ebeveyn telefonunun Tailscale adresi + ortak anahtar tek bir kısa kodda.
 * Örnek: "96.73.23-482913"  ->  adres http://100.96.73.23:8080, anahtar 482913
 * Böylece çocuğun telefonuna iki ayrı şey (adres + anahtar) yazılıp karıştırılmaz; QR okunamazsa
 * tek bir kod elle yazılır.
 */
final class Pairing {
    private Pairing() {
    }

    /** Bu telefonun Tailscale (100.x.y.z) adresleri. Boşsa Tailscale bu telefonda bağlı değil demektir. */
    static List<String> tailscaleIps() {
        ArrayList<String> out = new ArrayList<String>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        String h = a.getHostAddress();
                        if (h != null && isTailscaleIp(h)) out.add(h);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** Bu telefonun ev ağı (Wi-Fi) adresleri: 192.168.x.x, 10.x.x.x, 172.16-31.x.x. */
    static List<String> lanIps() {
        ArrayList<String> wifi = new ArrayList<String>();
        ArrayList<String> other = new ArrayList<String>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp()) continue;
                String n = ni.getName() == null ? "" : ni.getName();
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress() && a.isSiteLocalAddress()) {
                        String h = a.getHostAddress();
                        if (h == null || isTailscaleIp(h)) continue;
                        if (n.startsWith("wlan")) wifi.add(h);
                        else other.add(h);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        wifi.addAll(other);
        return wifi;
    }

    /** Eşleştirme kodunda kullanılacak adres: Tailscale varsa o (her yerden çalışır), yoksa ev Wi-Fi adresi. */
    static String codeIp() {
        List<String> ts = tailscaleIps();
        if (!ts.isEmpty()) return ts.get(0);
        List<String> lan = lanIps();
        return lan.isEmpty() ? "" : lan.get(0);
    }

    /** Tailscale adresleri 100.64.0.0 - 100.127.255.255 aralığındadır. */
    static boolean isTailscaleIp(String ip) {
        String[] p = ip.split("\\.");
        if (p.length != 4 || !"100".equals(p[0])) return false;
        try {
            int b = Integer.parseInt(p[1]);
            return b >= 64 && b <= 127;
        } catch (Exception e) {
            return false;
        }
    }

    static String newKey() {
        SecureRandom r = new SecureRandom();
        return String.valueOf(100000 + r.nextInt(900000));
    }

    /** "100.96.73.23" + "482913" -> "96.73.23-482913" */
    static String makeCode(String ip, String key) {
        String shortIp = ip.startsWith("100.") ? ip.substring(4) : ip;
        return shortIp + "-" + key;
    }

    /** Sunucu adresinden IP'yi çıkarır: "http://100.96.73.23:8080" -> "100.96.73.23" (yoksa ""). */
    static String ipOfServer(String server) {
        if (server == null) return "";
        String s = server.trim();
        int i = s.indexOf("://");
        if (i >= 0) s = s.substring(i + 3);
        int c = s.indexOf(':');
        if (c >= 0) s = s.substring(0, c);
        int sl = s.indexOf('/');
        if (sl >= 0) s = s.substring(0, sl);
        return s;
    }

    /**
     * Elle yazılan ya da QR'dan gelen kodu çözer. Kabul ettikleri:
     * "96.73.23-482913", "100.96.73.23-482913", aralarında tire yerine boşluk / alt çizgi olsa da olur.
     * @return {sunucuAdresi, anahtar} ya da geçersizse null
     */
    static String[] parseCode(String code) {
        if (code == null) return null;
        String c = code.trim();
        int i = 0;
        while (i < c.length() && (Character.isDigit(c.charAt(i)) || c.charAt(i) == '.')) i++;
        String ip = c.substring(0, i);
        String rest = c.substring(i);
        int j = 0;
        while (j < rest.length() && "-–—_ /:".indexOf(rest.charAt(j)) >= 0) j++;
        if (j == 0) return null; // ayraç yok
        String key = rest.substring(j).trim();
        if (key.isEmpty()) return null;

        String[] parts = ip.split("\\.");
        if (parts.length == 3) {
            ip = "100." + ip;
            parts = ip.split("\\.");
        }
        if (parts.length != 4) return null;
        for (String p : parts) {
            if (p.isEmpty() || p.length() > 3) return null;
            int v = Integer.parseInt(p);
            if (v < 0 || v > 255) return null;
        }
        return new String[]{"http://" + ip + ":" + RelayService.PORT, key};
    }
}
