package com.aile.ekran;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.security.MessageDigest;

/**
 * Ev Wi-Fi'ı üzerinden doğrudan bağlantı (Tailscale olmadan).
 *
 * Ebeveyn telefonu ağda kendini "_dartexaile._tcp" adıyla duyurur (Android'in yerleşik ağ keşfi, NSD/mDNS).
 * Çocuk telefonu aynı Wi-Fi'daysa onu kendiliğinden bulur ve Tailscale kapalı olsa bile bağlanır.
 * İsimde ortak anahtarın kısa bir parmak izi var: aynı ağda başka bir ebeveyn telefonu olsa bile
 * sadece kendi ebeveynini seçer. Anahtarın kendisi ağa duyurulmaz.
 *
 * Family Link'li ya da Tailscale'i sürekli kapanan bir telefon evdeyken bu sayede bağlı kalır.
 */
final class Lan {
    private Lan() {
    }

    static final String TYPE = "_dartexaile._tcp";
    private static final String PREFIX = "DartexAile-";

    private static NsdManager.RegistrationListener regListener;
    private static volatile boolean discovering = false;
    private static volatile long lastKick = 0;

    private static SharedPreferences p(Context c) {
        return c.getApplicationContext().getSharedPreferences("lan", Context.MODE_PRIVATE);
    }

    static String fingerprint(String key) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(("dartex-aile:" + key).getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 4; i++) sb.append(String.format("%02x", h[i]));
            return sb.toString();
        } catch (Exception e) {
            return "0";
        }
    }

    /** Wi-Fi'da en son bulunan ebeveyn adresi (örn. http://192.168.1.34:8080) ya da "". */
    static String server(Context c) {
        return p(c).getString("server", "");
    }

    private static void save(Context c, String server) {
        p(c).edit().putString("server", server).putLong("ts", System.currentTimeMillis()).apply();
    }

    // ------------------------------------------------------------------ ebeveyn tarafı

    static synchronized void register(Context c) {
        if (regListener != null) return;
        String key = Config.key(c);
        if (key.isEmpty()) return;
        try {
            NsdManager nsd = (NsdManager) c.getApplicationContext().getSystemService(Context.NSD_SERVICE);
            NsdServiceInfo info = new NsdServiceInfo();
            info.setServiceName(PREFIX + fingerprint(key));
            info.setServiceType(TYPE);
            info.setPort(RelayService.PORT);
            regListener = new NsdManager.RegistrationListener() {
                @Override
                public void onRegistrationFailed(NsdServiceInfo s, int errorCode) {
                    synchronized (Lan.class) {
                        regListener = null;
                    }
                }

                @Override
                public void onUnregistrationFailed(NsdServiceInfo s, int errorCode) {
                }

                @Override
                public void onServiceRegistered(NsdServiceInfo s) {
                }

                @Override
                public void onServiceUnregistered(NsdServiceInfo s) {
                }
            };
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, regListener);
        } catch (Exception e) {
            regListener = null;
        }
    }

    static synchronized void unregister(Context c) {
        if (regListener == null) return;
        try {
            NsdManager nsd = (NsdManager) c.getApplicationContext().getSystemService(Context.NSD_SERVICE);
            nsd.unregisterService(regListener);
        } catch (Exception ignored) {
        }
        regListener = null;
    }

    // ------------------------------------------------------------------ çocuk tarafı

    /**
     * Wi-Fi'da ebeveyn telefonunu ~20 sn arar, bulursa adresini kaydeder. Pil harcamasın diye sürekli
     * aramaz: en fazla 45 sn'de bir başlatılır (bağlantı koptuğunda ve birkaç dakikada bir çağrılır).
     */
    static void kick(Context ctx) {
        final Context c = ctx.getApplicationContext();
        if (!"child".equals(Config.mode(c))) return;
        long now = System.currentTimeMillis();
        if (discovering || now - lastKick < 45000) return;
        lastKick = now;
        final String want = PREFIX + fingerprint(Config.key(c));
        final NsdManager nsd = (NsdManager) c.getSystemService(Context.NSD_SERVICE);
        if (nsd == null) return;
        final Handler h = new Handler(Looper.getMainLooper());

        final NsdManager.DiscoveryListener[] holder = new NsdManager.DiscoveryListener[1];
        final Runnable stop = new Runnable() {
            @Override
            public void run() {
                if (holder[0] != null) {
                    try {
                        nsd.stopServiceDiscovery(holder[0]);
                    } catch (Exception ignored) {
                    }
                    holder[0] = null;
                }
                discovering = false;
            }
        };
        final boolean[] resolving = {false};
        holder[0] = new NsdManager.DiscoveryListener() {
            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                holder[0] = null;
                discovering = false;
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {
            }

            @Override
            public void onDiscoveryStarted(String serviceType) {
            }

            @Override
            public void onDiscoveryStopped(String serviceType) {
            }

            @Override
            public void onServiceFound(NsdServiceInfo s) {
                String name = s.getServiceName();
                if (name == null || !name.startsWith(want)) return;
                synchronized (resolving) {
                    if (resolving[0]) return;
                    resolving[0] = true;
                }
                try {
                    nsd.resolveService(s, new NsdManager.ResolveListener() {
                        @Override
                        public void onResolveFailed(NsdServiceInfo si, int errorCode) {
                            synchronized (resolving) {
                                resolving[0] = false;
                            }
                        }

                        @Override
                        @SuppressWarnings("deprecation")
                        public void onServiceResolved(NsdServiceInfo si) {
                            InetAddress a = si.getHost();
                            if (a instanceof Inet4Address) {
                                String ip = a.getHostAddress();
                                if (ip != null && !Pairing.isTailscaleIp(ip)) {
                                    save(c, "http://" + ip + ":" + si.getPort());
                                }
                            }
                            h.post(stop);
                        }
                    });
                } catch (Exception e) {
                    synchronized (resolving) {
                        resolving[0] = false;
                    }
                }
            }

            @Override
            public void onServiceLost(NsdServiceInfo s) {
            }
        };
        try {
            discovering = true;
            nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, holder[0]);
            h.postDelayed(stop, 20000);
        } catch (Exception e) {
            holder[0] = null;
            discovering = false;
        }
    }
}
