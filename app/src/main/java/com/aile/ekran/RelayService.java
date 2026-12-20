package com.aile.ekran;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Ebeveyn telefonunda çalışan küçük sunucu (PC'ye gerek kalmaz).
 * Çocuk telefonu buraya bağlanır: kilit olayı gelince bildirim gösterilir,
 * izlenirken ekran kareleri buradan Viewer'a akar.
 */
public class RelayService extends Service {
    static final int PORT = 8080;
    static volatile boolean running = false;
    private static final String ALERT = "aile_uyari";
    /** Çocuk telefonu bu süre içinde bir şey (ping/kare/olay) gönderdiyse "bağlı" sayılır. Çocuk telefonu
     * her ~15 sn'de bir sinyal gönderiyor (UnlockService.pingLoop); birkaç ping kaybolsa bile durumun
     * "bağlı değil"e düşüp hemen geri gelmesini (titreşmeyi) önlemek için eşik geniş tutuluyor. */
    private static final long ONLINE_WINDOW_MS = 40000;

    private ServerSocket server;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final AtomicInteger nid = new AtomicInteger(100);

    /** Birden fazla çocuk telefonunu ayrı ayrı takip edebilmek için her cihazın kendi durumu. */
    private static class Dev {
        final Object cond = new Object();
        volatile long seq = System.currentTimeMillis();
        volatile byte[] frame;
        volatile long frameTs;
        volatile long lastSeen = 0;
        volatile long watchSeen = 0;
        /** Ekran paylaşımı servisi (CaptureService) her 1-2 sn'de /cmd'ye uğrar: paylaşım açık mı buradan anlaşılır. */
        volatile long cmdSeen = 0;
        volatile long lastUnlockTs = 0;
        volatile String lastUnlock = "";
        /** Ekran paylasimi en son neden/ne zaman kapandi (cocuk telefonu bildirir). */
        volatile String stopWhy = "";
        /** Cocuk telefonunda zorunlu mod gercekten calisiyor mu (1), calismiyor mu (0), bilinmiyor (-1). */
        volatile int gateOk = -1;
        /** Bir onceki kontrolde paylasim aciksa true (kapaninca bildirim icin). */
        boolean wasSharing = false;
        /** Paylasim kapandi diye bekleyen uyari: kapanma ani (0 = bekleyen yok) ve son uyari zamani. */
        long lostAt = 0;
        long lastStopNotif = 0;
        volatile long stopAt = 0;
        /** Ebeveyn "Bunu aç"a bastığı an (0 = istek yok). Çocuk paylaşımı başlatana kadar çocuğa "ask=1" gider. */
        volatile long askAt = 0;
        /** Çocuk telefonunun elindeki PIN özetinin etiketi (ebeveynin PIN'i ona ulaştı mı diye). */
        volatile String pinTag = "";
        final ArrayList<String> events = new ArrayList<String>();
    }

    private final java.util.concurrent.ConcurrentHashMap<String, Dev> devices =
            new java.util.concurrent.ConcurrentHashMap<String, Dev>();
    /** Yanlış eşleştirme koduyla (yanlış anahtarla) bağlanmaya çalışan telefonlar: ad -> son deneme zamanı.
     * Ebeveyn ekranında "bu telefonda kod yanlış" diye gösterilir, yoksa sessizce reddedilip kaybolurlardı. */
    private final java.util.concurrent.ConcurrentHashMap<String, Long> rejected =
            new java.util.concurrent.ConcurrentHashMap<String, Long>();

    private static String normDevice(String name) {
        return (name == null || name.trim().isEmpty()) ? "Bilinmeyen telefon" : name.trim();
    }

    private Dev dev(String name) {
        String key = normDevice(name);
        Dev d = devices.get(key);
        if (d == null) {
            Dev nd = new Dev();
            Dev prev = devices.putIfAbsent(key, nd);
            d = (prev != null) ? prev : nd;
        }
        return d;
    }

    /** device parametresi boşsa, en son haber veren cihazı seçer (eski tek-cihaz istemcileriyle uyum).
     * Hiç cihaz yoksa null döner (izleme isteği yüzünden listeye hayalet cihaz eklenmesin). */
    private Dev mostRecentDevice() {
        Dev best = null;
        long bestSeen = -1;
        for (Dev d : devices.values()) {
            if (d.lastSeen > bestSeen) {
                bestSeen = d.lastSeen;
                best = d;
            }
        }
        return best;
    }
    /** Arama kayıtları: en yeni ekte en üstte olacak şekilde disk üstünde tutulur. */
    private final ArrayList<JSONObject> calls = new ArrayList<JSONObject>();
    private static final int MAX_CALLS = 1000;

    // Servis gercekten calisiyor mu diye bekci (KeepAliveReceiver) buradan anlar.
    private final Handler hbHandler = new Handler(Looper.getMainLooper());
    private final Runnable hbRunnable = new Runnable() {
        @Override
        public void run() {
            Config.setHeartbeat(RelayService.this, "relay");
            hbHandler.postDelayed(this, 60000);
        }
    };

    // Tailscale nöbetçisi: telefon Tailscale'i kapattıysa (pil tasarrufu vb.) 20 sn içinde fark edip
    // yeniden bağlanmasını ister. Ayrıca ağ değiştiyse (Wi-Fi açıldı) Wi-Fi duyurusunu tazeler.
    private final Runnable tsWatch = new Runnable() {
        @Override
        public void run() {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    TailscaleHelper.ensureConnected(RelayService.this);
                }
            }).start();
            Lan.register(RelayService.this);
            hbHandler.postDelayed(this, 20000);
        }
    };

    private File callsFile() {
        return new File(getFilesDir(), "calls.jsonl");
    }

    private void loadCalls() {
        calls.clear();
        File f = callsFile();
        if (!f.exists()) return;
        try {
            RandomAccessFile raf = new RandomAccessFile(f, "r");
            String line;
            while ((line = raf.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                try {
                    calls.add(new JSONObject(new String(line.getBytes("ISO-8859-1"), "UTF-8")));
                } catch (Exception ignored) {
                }
            }
            raf.close();
            while (calls.size() > MAX_CALLS) calls.remove(0);
        } catch (Exception ignored) {
        }
    }

    private void appendCall(JSONObject o) {
        synchronized (calls) {
            calls.add(o);
            if (calls.size() > MAX_CALLS) calls.remove(0);
            try {
                FileOutputStream fo = new FileOutputStream(callsFile(), true);
                fo.write((o.toString() + "\n").getBytes("UTF-8"));
                fo.close();
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        loadCalls();
        Notification n = Util.notif(this, "Dartex Aile Ekranı çalışıyor");
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(3, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(3, n);
        }
        running = true;
        pool.execute(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        });
        hbHandler.post(hbRunnable);
        hbHandler.postDelayed(tsWatch, 3000);
        KeepAlive.schedule(this);
        shareWatch.postDelayed(shareWatchRun, 5000);
    }

    // Cocuk telefonu hala bagliyken ekran paylasimi acikken kapanirsa ebeveyne hemen bildirim gonder.
    private final android.os.Handler shareWatch = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable shareWatchRun = new Runnable() {
        @Override
        public void run() {
            try {
                long now = System.currentTimeMillis();
                for (java.util.Map.Entry<String, Dev> e : devices.entrySet()) {
                    Dev d = e.getValue();
                    boolean sharing = d.cmdSeen > 0 && now - d.cmdSeen < 10000;
                    boolean connected = d.lastSeen > 0 && now - d.lastSeen < 40000;
                    // Ag kisa sure kesilip gelince (paylasim "kapandi-acildi" diye titrer) 50 bildirim
                    // yagmasin: uyari ancak kapali hal 30 sn surerse ve son uyariden en az 5 dk sonra gelir.
                    if (sharing) {
                        d.lostAt = 0;
                    } else if (d.wasSharing && d.lostAt == 0) {
                        d.lostAt = now;
                    }
                    if (!sharing && d.lostAt > 0 && connected
                            && now - d.lostAt >= 30000 && now - d.lastStopNotif >= 5 * 60 * 1000L) {
                        d.lastStopNotif = now;
                        d.lostAt = 0;
                        notifyShareStopped(e.getKey(), d);
                    }
                    d.wasSharing = sharing;
                }
            } catch (Exception ignored) {
            }
            if (running) shareWatch.postDelayed(this, 5000);
        }
    };

    private void notifyShareStopped(String deviceName, Dev d) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel(ALERT) == null) {
            nm.createNotificationChannel(new NotificationChannel(
                    ALERT, "Çocuğun telefonu açıldı", NotificationManager.IMPORTANCE_HIGH));
        }
        Intent i = new Intent(this, ViewerActivity.class);
        i.putExtra(ViewerActivity.EXTRA_DEVICE, deviceName);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, deviceName.hashCode() + 1, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String why = (d.stopWhy != null && !d.stopWhy.isEmpty()
                && System.currentTimeMillis() - d.stopAt < 60000) ? d.stopWhy : "";
        Notification n = new Notification.Builder(this, ALERT)
                .setSmallIcon(R.drawable.ic_app)
                .setContentTitle(deviceName + " ekran paylaşımını kapattı")
                .setContentText(why.isEmpty() ? "Telefon hâlâ bağlı, ama ekranı artık görünmüyor." : why)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        nm.notify(2000 + Math.abs(deviceName.hashCode() % 1000), n);
    }

    private void acceptLoop() {
        try {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(PORT));
            while (running) {
                final Socket s = server.accept();
                pool.execute(new Runnable() {
                    @Override
                    public void run() {
                        handle(s);
                    }
                });
            }
        } catch (Exception ignored) {
            // port dolu ya da servis kapatıldı
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') bos.write(c);
            if (bos.size() > 8192) throw new IOException("satir cok uzun");
        }
        if (c == -1 && bos.size() == 0) return null;
        return bos.toString("UTF-8");
    }

    private static byte[] readFully(InputStream in, int n) throws IOException {
        byte[] b = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(b, off, n - off);
            if (r < 0) throw new IOException("govde eksik");
            off += r;
        }
        return b;
    }

    private static String reason(int code) {
        switch (code) {
            case 200: return "OK";
            case 204: return "No Content";
            case 400: return "Bad Request";
            case 401: return "Unauthorized";
            case 404: return "Not Found";
            case 413: return "Payload Too Large";
            default: return "Error";
        }
    }

    private void respond(OutputStream out, int code, String type, byte[] body, String[][] headers) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason(code)).append("\r\n");
        sb.append("Content-Type: ").append(type).append("\r\n");
        sb.append("Content-Length: ").append(body.length).append("\r\n");
        sb.append("Connection: close\r\n");
        if (headers != null) {
            for (String[] h : headers) {
                sb.append(h[0]).append(": ").append(h[1]).append("\r\n");
            }
        }
        sb.append("\r\n");
        out.write(sb.toString().getBytes("UTF-8"));
        if (body.length > 0) out.write(body);
        out.flush();
    }

    private void text(OutputStream out, int code, String s) throws IOException {
        respond(out, code, "text/plain; charset=utf-8", s.getBytes("UTF-8"), null);
    }

    private void handle(Socket s) {
        try {
            s.setSoTimeout(20000);
            InputStream in = new java.io.BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();

            String reqLine = readLine(in);
            if (reqLine == null) return;
            String[] parts = reqLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0];
            String target = parts[1];

            int contentLen = 0;
            String key = "";
            String deviceHeader = "";
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int i = line.indexOf(':');
                if (i < 0) continue;
                String name = line.substring(0, i).trim().toLowerCase(Locale.ROOT);
                String val = line.substring(i + 1).trim();
                if (name.equals("content-length")) {
                    contentLen = Integer.parseInt(val);
                } else if (name.equals("x-key")) {
                    key = val;
                } else if (name.equals("x-device")) {
                    try {
                        deviceHeader = java.net.URLDecoder.decode(val, "UTF-8");
                    } catch (Exception ignored) {
                    }
                }
            }

            String path = target;
            String query = "";
            int qi = target.indexOf('?');
            if (qi >= 0) {
                path = target.substring(0, qi);
                query = target.substring(qi + 1);
            }

            if (path.equals("/")) {
                text(out, 200, "Dartex Aile Ekrani sunucusu calisiyor");
                return;
            }
            String expected = Config.key(this);
            if (expected.isEmpty() || !MessageDigest.isEqual(key.getBytes("UTF-8"), expected.getBytes("UTF-8"))) {
                if (!deviceHeader.trim().isEmpty()) {
                    rejected.put(normDevice(deviceHeader), System.currentTimeMillis());
                }
                text(out, 401, "yetkisiz");
                return;
            }
            if (!deviceHeader.trim().isEmpty()) rejected.remove(normDevice(deviceHeader));

            byte[] body = new byte[0];
            if (contentLen > 2000000) {
                text(out, 413, "cok buyuk");
                return;
            }
            if (contentLen > 0) body = readFully(in, contentLen);

            long now = System.currentTimeMillis();

            if (path.equals("/cmd")) {
                Dev d = dev(deviceHeader);
                d.lastSeen = now;
                d.cmdSeen = now;
                text(out, 200, (now - d.watchSeen < 8000) ? "1" : "0");

            } else if (path.equals("/forget") && method.equals("POST")) {
                // Ebeveyn listeden bir telefonu kaldırır (ör. adı değişmiş eski kayıt).
                String name = "";
                for (String kv : query.split("&")) {
                    if (kv.startsWith("device=")) {
                        try {
                            name = java.net.URLDecoder.decode(kv.substring(7), "UTF-8");
                        } catch (Exception ignored) {
                        }
                    }
                }
                devices.remove(normDevice(name));
                rejected.remove(normDevice(name));
                text(out, 200, "ok");

            } else if (path.equals("/ask")) {
                // Ebeveyn "Bunu aç"a basti: çocuk telefonunun ekranında büyük "Ekran paylaş" çıksın.
                String deviceParam = "";
                for (String kv : query.split("&")) {
                    if (kv.startsWith("device=")) {
                        try {
                            deviceParam = java.net.URLDecoder.decode(kv.substring(7), "UTF-8");
                        } catch (Exception ignored) {
                        }
                    }
                }
                Dev d = deviceParam.isEmpty() ? mostRecentDevice() : devices.get(normDevice(deviceParam));
                if (d == null) {
                    text(out, 404, "cihaz yok");
                } else {
                    d.askAt = now;
                    text(out, 200, "ok");
                }

            } else if (path.equals("/ping")) {
                // Çocuk telefonu ekran paylaşımı kapalıyken de ~15 sn'de bir buraya uğrar; tek amacı
                // "bağlı" durumunu taze tutmak (ekran paylaşımı açık değilse başka hiçbir istek gelmez).
                Dev d = dev(deviceHeader);
                d.lastSeen = now;
                for (String kv : query.split("&")) {
                    if (kv.startsWith("gate=")) {
                        d.gateOk = kv.endsWith("1") ? 1 : 0;
                    } else if (kv.startsWith("why=")) {
                        try {
                            d.stopWhy = java.net.URLDecoder.decode(kv.substring(4), "UTF-8");
                            d.stopAt = System.currentTimeMillis();
                        } catch (Exception ignored) {
                        }
                    } else if (kv.startsWith("pv=")) {
                        d.pinTag = kv.substring(3);
                    }
                }
                // Ebeveynin PIN'i (tuzlu özet) çocuk telefonuna burada gider; PIN yoksa "pin=" boş gider
                // ve çocuk telefonundaki PIN de kalkar. Eski çocuk uygulamaları gövdeyi okumaz.
                boolean askPending = d.askAt > 0 && d.cmdSeen < d.askAt && now - d.askAt < 10 * 60 * 1000L;
                text(out, 200, "ok\npin=" + Config.pinSync(this) + "\nask=" + (askPending ? "1" : "0"));

            } else if (path.equals("/frame") && method.equals("GET")) {
                long since = 0;
                String deviceParam = "";
                for (String kv : query.split("&")) {
                    if (kv.startsWith("since=")) {
                        try {
                            since = Long.parseLong(kv.substring(6));
                        } catch (Exception ignored) {
                        }
                    } else if (kv.startsWith("device=")) {
                        try {
                            deviceParam = java.net.URLDecoder.decode(kv.substring(7), "UTF-8");
                        } catch (Exception ignored) {
                        }
                    }
                }
                Dev d = deviceParam.isEmpty() ? mostRecentDevice() : devices.get(normDevice(deviceParam));
                if (d == null) {
                    // Bu adla hiç bağlanan olmadı: kayıt açmadan "bağlı değil" de.
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException ignored) {
                    }
                    respond(out, 204, "text/plain", new byte[0], new String[][]{{"X-Child", "0"}, {"X-Sharing", "0"}});
                    return;
                }
                d.watchSeen = now;
                byte[] f;
                long sq;
                long fts;
                synchronized (d.cond) {
                    long deadline = System.currentTimeMillis() + 6000;
                    while (!(d.seq > since && d.frame != null)) {
                        long left = deadline - System.currentTimeMillis();
                        if (left <= 0) break;
                        d.cond.wait(left);
                    }
                    f = d.frame;
                    sq = d.seq;
                    fts = d.frameTs;
                }
                long t2 = System.currentTimeMillis();
                d.watchSeen = t2;
                String child = (t2 - d.lastSeen < ONLINE_WINDOW_MS) ? "1" : "0";
                String sharing = (t2 - d.cmdSeen < 10000) ? "1" : "0";
                if (f == null || sq <= since) {
                    respond(out, 204, "text/plain", new byte[0], new String[][]{
                            {"X-Child", child}, {"X-Sharing", sharing}});
                } else {
                    respond(out, 200, "image/jpeg", f, new String[][]{
                            {"X-Seq", String.valueOf(sq)},
                            {"X-Age", String.format(Locale.US, "%.1f", (t2 - fts) / 1000.0)},
                            {"X-Child", child}, {"X-Sharing", sharing}});
                }

            } else if (path.equals("/frame") && method.equals("POST")) {
                Dev d = dev(deviceHeader);
                synchronized (d.cond) {
                    d.frame = body;
                    d.frameTs = System.currentTimeMillis();
                    d.seq++;
                    d.cond.notifyAll();
                }
                d.lastSeen = now;
                text(out, 200, "ok");

            } else if (path.equals("/event") && method.equals("POST")) {
                JSONObject ev = new JSONObject(new String(body, "UTF-8"));
                String etype = ev.optString("type");
                String devName = normDevice(deviceHeader);
                Dev d = dev(devName);
                if ("unlock".equals(etype)) {
                    long ts = ev.optLong("ts", now);
                    String when = new SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(new Date(ts));
                    synchronized (d.events) {
                        d.events.add(when);
                        if (d.events.size() > 200) d.events.remove(0);
                    }
                    d.lastUnlockTs = ts;
                    d.lastUnlock = when;
                    d.lastSeen = now;
                    notifyUnlock(devName, when.substring(11));
                } else if ("calls".equals(etype)) {
                    JSONArray items = ev.optJSONArray("items");
                    if (items != null) {
                        for (int i = 0; i < items.length(); i++) {
                            JSONObject it = items.getJSONObject(i);
                            it.put("device", devName);
                            appendCall(it);
                        }
                    }
                    d.lastSeen = now;
                }
                text(out, 200, "ok");

            } else if (path.equals("/calls")) {
                JSONArray arr = new JSONArray();
                synchronized (calls) {
                    int start = Math.max(0, calls.size() - 300);
                    for (int i = calls.size() - 1; i >= start; i--) arr.put(calls.get(i));
                }
                respond(out, 200, "application/json; charset=utf-8", arr.toString().getBytes("UTF-8"), null);

            } else if (path.equals("/status")) {
                JSONObject o = new JSONObject();
                JSONArray arr = new JSONArray();
                boolean anyOnline = false;
                String latestUnlock = "";
                long latestTs = -1;
                for (java.util.Map.Entry<String, Dev> e : devices.entrySet()) {
                    Dev d = e.getValue();
                    boolean online = now - d.lastSeen < ONLINE_WINDOW_MS;
                    if (online) anyOnline = true;
                    if (d.lastUnlockTs > latestTs) {
                        latestTs = d.lastUnlockTs;
                        latestUnlock = d.lastUnlock;
                    }
                    JSONObject dj = new JSONObject();
                    dj.put("name", e.getKey());
                    dj.put("online", online);
                    dj.put("sharing", now - d.cmdSeen < 10000);
                    dj.put("seen_ago", d.lastSeen == 0 ? -1 : (now - d.lastSeen) / 1000);
                    dj.put("last_unlock", d.lastUnlock);
                    dj.put("watching", now - d.watchSeen < 8000);
                    dj.put("stop_why", d.stopWhy);
                    dj.put("gate_ok", d.gateOk);
                    dj.put("pin_ok", Config.pinTag(this).equals(d.pinTag));
                    dj.put("stop_ago", d.stopAt == 0 ? -1 : (System.currentTimeMillis() - d.stopAt) / 1000);
                    arr.put(dj);
                }
                JSONArray rej = new JSONArray();
                for (java.util.Map.Entry<String, Long> e : rejected.entrySet()) {
                    if (now - e.getValue() < 5 * 60 * 1000) rej.put(e.getKey());
                }
                o.put("pin_set", Config.hasPin(this));
                o.put("child_online", anyOnline);
                o.put("last_unlock", latestUnlock);
                o.put("devices", arr);
                o.put("rejected", rej);
                respond(out, 200, "application/json; charset=utf-8", o.toString().getBytes("UTF-8"), null);

            } else {
                text(out, 404, "yok");
            }
        } catch (Exception ignored) {
            // bozuk istek / bağlantı koptu
        } finally {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void notifyUnlock(String deviceName, String time) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel(ALERT) == null) {
            nm.createNotificationChannel(new NotificationChannel(
                    ALERT, "Çocuğun telefonu açıldı", NotificationManager.IMPORTANCE_HIGH));
        }
        Intent i = new Intent(this, ViewerActivity.class);
        i.putExtra(ViewerActivity.EXTRA_DEVICE, deviceName);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, deviceName.hashCode(), i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this, ALERT)
                .setSmallIcon(R.drawable.ic_app)
                .setContentTitle(deviceName + " açıldı")
                .setContentText(time + " — ekranı görmek için dokun")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        nm.notify(3000 + Math.abs(deviceName.hashCode() % 1000), n);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Kullanıcı uygulamayı Son Uygulamalar'dan kaydırıp attı: sunucuyu ~1,5 sn sonra geri başlat.
        try {
            KeepAlive.scheduleSoon(this, 1500);
        } catch (Exception ignored) {
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        hbHandler.removeCallbacks(hbRunnable);
        hbHandler.removeCallbacks(tsWatch);
        Lan.unregister(this);
        running = false;
        try {
            if (server != null) server.close();
        } catch (Exception ignored) {
        }
        pool.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
