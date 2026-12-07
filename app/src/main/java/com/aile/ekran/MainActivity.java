package com.aile.ekran;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.gms.tasks.OnCanceledListener;
import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanner;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;

import org.json.JSONObject;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;

public class MainActivity extends Activity {
    private static final int REQ_CAPTURE = 100;
    private static final int REQ_NOTIF = 101;

    private EditText serverEt, keyEt, deviceEt;
    private RadioButton childRb, parentRb;
    private LinearLayout actions;
    private LinearLayout chip;
    private TextView statusTv;

    // Ebeveyn modunda otomatik durum kontrolü için.
    private final Handler poll = new Handler(Looper.getMainLooper());
    private boolean lastChildOnline = false;
    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            checkConnection(true);
            poll.postDelayed(this, 5000);
        }
    };

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    // ---- Görsel yardımcılar: kart, başlık, yardımcı metin, birincil/ikincil düğme ----

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundResource(R.drawable.bg_card);
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(16);
        c.setLayoutParams(lp);
        return c;
    }

    private TextView sectionTitle(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(getResources().getColor(R.color.text_primary));
        t.setTextSize(16);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setPadding(0, 0, 0, dp(8));
        return t;
    }

    private TextView label(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(getResources().getColor(R.color.text_secondary));
        t.setTextSize(13);
        t.setPadding(0, dp(10), 0, dp(4));
        return t;
    }

    private Button btn(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setBackgroundResource(R.drawable.bg_button_secondary);
        b.setTextColor(getResources().getColor(R.color.primary));
        b.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        return b;
    }

    private Button btnPrimary(String s, View.OnClickListener l) {
        Button b = btn(s, l);
        b.setBackgroundResource(R.drawable.bg_button_primary);
        b.setTextColor(getResources().getColor(R.color.text_on_primary));
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        return b;
    }

    /** Durum rozetini (nokta + yazı) belirtilen renk ve metinle günceller. kind: green/gray/red/amber */
    private void setChip(String text, String kind) {
        chip.removeAllViews();
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(12), dp(8), dp(12), dp(8));
        int pillRes, dotRes;
        if ("green".equals(kind)) {
            pillRes = R.drawable.bg_status_green;
            dotRes = R.drawable.dot_green;
        } else if ("red".equals(kind)) {
            pillRes = R.drawable.bg_status_red;
            dotRes = R.drawable.dot_red;
        } else if ("amber".equals(kind)) {
            pillRes = R.drawable.bg_status_amber;
            dotRes = R.drawable.dot_amber;
        } else {
            pillRes = R.drawable.bg_status_gray;
            dotRes = R.drawable.dot_gray;
        }
        chip.setBackgroundResource(pillRes);
        View dot = new View(this);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(10), dp(10));
        dlp.rightMargin = dp(8);
        dot.setLayoutParams(dlp);
        dot.setBackgroundResource(dotRes);
        chip.addView(dot);
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(getResources().getColor(R.color.text_primary));
        chip.addView(tv);
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);

        // dartextools.com uzerinden surum/erisim kontrolu: site yayinda ise guncelleme uyarisi
        // veya uzaktan kapatma gosterir; site henuz yoksa sessizce atlanir, uygulamayi etkilemez.
        UpdateChecker.check(this);

        // Bekci alarmi: servis arka planda olduyse (ozellikle MIUI gibi agresif telefonlarda)
        // birkaç dakika icinde kendini fark edip yeniden baslatir, Tailscale'e de sessizce
        // yeniden katilmayi dener.
        KeepAlive.schedule(this);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);

        // Üst başlık çubuğu
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(getResources().getColor(R.color.primary));
        header.setPadding(dp(20), dp(22), dp(20), dp(22));
        TextView title = new TextView(this);
        title.setText("Dartex Aile Ekranı");
        title.setTextSize(20);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        title.setTextColor(getResources().getColor(R.color.text_on_primary));
        header.addView(title);
        outer.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));
        sv.addView(root);
        outer.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Durum kartı
        LinearLayout statusCard = card();
        statusCard.addView(sectionTitle("Durum"));
        chip = new LinearLayout(this);
        statusCard.addView(chip);
        statusTv = new TextView(this);
        statusTv.setTextColor(getResources().getColor(R.color.text_secondary));
        statusTv.setPadding(0, dp(10), 0, 0);
        statusCard.addView(statusTv);
        root.addView(statusCard);

        // Hızlı kurulum kartı
        LinearLayout setupCard = card();
        setupCard.addView(sectionTitle("Hızlı kurulum"));
        setupCard.addView(btnPrimary("📷  QR ile Kur (Kodu Tara)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                scanQr();
            }
        }));
        setupCard.addView(label("Diğer telefondaki QR kodu okut — adres ve anahtar otomatik dolar, "
                + "Tailscale de varsa hesaba girmeden otomatik bağlanır."));
        setupCard.addView(btn("Tailscale'i Aç / Kur", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                TailscaleHelper.openOrInstall(MainActivity.this);
            }
        }));
        root.addView(setupCard);

        // Elle ayarlar kartı
        LinearLayout manualCard = card();
        manualCard.addView(sectionTitle("Elle ayarlar (QR çalışmazsa)"));
        manualCard.addView(label("Ebeveyn telefonunun adresi (örn. http://100.x.y.z:8080) — "
                + "ÇOCUĞUN telefonunda doldur, ebeveyn telefonunda BOŞ bırak."));
        serverEt = new EditText(this);
        serverEt.setSingleLine(true);
        serverEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        String shown = Config.server(this);
        if (shown.equals(Config.LOCAL)) shown = "";
        serverEt.setText(shown);
        manualCard.addView(serverEt);

        manualCard.addView(label("Ortak anahtar (iki telefonda ve sunucuda aynı)"));
        keyEt = new EditText(this);
        keyEt.setSingleLine(true);
        keyEt.setText(Config.key(this));
        manualCard.addView(keyEt);

        manualCard.addView(label("Bu telefonun adı (birden fazla çocuk telefonunu ayırt etmek için, örn. \"Ahmet'in telefonu\")"));
        deviceEt = new EditText(this);
        deviceEt.setSingleLine(true);
        deviceEt.setText(Config.deviceName(this));
        manualCard.addView(deviceEt);

        manualCard.addView(label("Bu telefon kimin?"));
        RadioGroup rg = new RadioGroup(this);
        childRb = new RadioButton(this);
        childRb.setId(View.generateViewId());
        childRb.setText("ÇOCUĞUN telefonu (kilit bildirimi + ekran paylaşımı)");
        parentRb = new RadioButton(this);
        parentRb.setId(View.generateViewId());
        parentRb.setText("BENİM telefonum (çocuğun ekranını izle)");
        rg.addView(childRb);
        rg.addView(parentRb);
        manualCard.addView(rg);
        String mode = Config.mode(this);
        if ("child".equals(mode)) childRb.setChecked(true);
        if ("parent".equals(mode)) parentRb.setChecked(true);

        manualCard.addView(btnPrimary("Kaydet", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                save();
            }
        }));
        root.addView(manualCard);

        // Moda özel eylemler kartı
        LinearLayout actionsCard = card();
        actionsCard.addView(sectionTitle("Yapılacaklar"));
        actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        actionsCard.addView(actions);
        root.addView(actionsCard);

        TextView crashLink = new TextView(this);
        crashLink.setText("Son hatayı göster / kopyala");
        crashLink.setTextColor(getResources().getColor(R.color.text_secondary));
        crashLink.setTextSize(12);
        crashLink.setPadding(dp(4), dp(8), dp(4), dp(24));
        crashLink.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showLastCrash();
            }
        });
        root.addView(crashLink);

        setContentView(outer);
        buildActions();

        applyServices();

        // Ebeveyn modunda uygulama açılınca doğrudan cihaz listesini göster.
        if (saved == null && "parent".equals(mode) && !Config.server(this).isEmpty()) {
            startActivity(new Intent(this, DevicesActivity.class));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyServices(); // izin ayarlarından dönüşte servisi yeniden tetikle (yeni izni yakalasın)
        checkPendingTailscaleJoin();
        refresh();
        if ("parent".equals(Config.mode(this))) {
            poll.removeCallbacks(pollRunnable);
            poll.post(pollRunnable);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        poll.removeCallbacks(pollRunnable);
    }

    /** Tailscale kurulumuna gönderilip bekleyen bir authkey varsa, kurulum bittiyse şimdi dener. */
    private void checkPendingTailscaleJoin() {
        String pending = Config.pendingTsAuthKey(this);
        if (!pending.isEmpty() && TailscaleHelper.isInstalled(this)) {
            TailscaleHelper.tryJoinWithAuthKey(this, pending);
            Config.setPendingTsAuthKey(this, "");
            Toast.makeText(this, "Tailscale kuruldu, ağına otomatik katılım denendi. Bağlanmazsa Tailscale'i aç "
                    + "ve aynı hesapla elle giriş yap.", Toast.LENGTH_LONG).show();
        }
    }

    private void save() {
        String server = serverEt.getText().toString().trim();
        String key = keyEt.getText().toString().trim();
        String deviceName = deviceEt.getText().toString().trim();
        String mode = childRb.isChecked() ? "child" : (parentRb.isChecked() ? "parent" : "");
        if (key.isEmpty() || mode.isEmpty()) {
            Toast.makeText(this, "Anahtarı yaz ve telefonun kime ait olduğunu seç", Toast.LENGTH_LONG).show();
            return;
        }
        if ("child".equals(mode) && deviceName.isEmpty()) {
            Toast.makeText(this, "Bu telefona bir isim ver (örn. \"Ahmet'in telefonu\") — birden fazla "
                    + "çocuk telefonunu ayırt edebilmek için gerekli.", Toast.LENGTH_LONG).show();
            return;
        }
        if ("parent".equals(mode) && server.isEmpty()) server = Config.LOCAL;
        if (!server.startsWith("http://") && !server.startsWith("https://")) {
            Toast.makeText(this, "Çocuk telefonunda adres http:// ile başlamalı (örn. http://100.x.y.z:8080)",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Config.setDeviceName(this, deviceName);
        Config.save(this, server, key, mode);
        applyServices();
        Toast.makeText(this, "Kaydedildi", Toast.LENGTH_SHORT).show();
        buildActions();
        refresh();
        if ("parent".equals(mode)) {
            poll.removeCallbacks(pollRunnable);
            poll.post(pollRunnable);
        } else {
            // Çocuk telefonu: kaydeder kaydetmez bağlantıyı birkaç kez otomatik dene, kullanıcı
            // elle düğmeye basmak zorunda kalmasın — "QR okutunca direkt bağlansın" isteği için.
            poll.removeCallbacks(pollRunnable);
            checkConnection(false);
            poll.postDelayed(new Runnable() {
                @Override
                public void run() {
                    checkConnection(false);
                }
            }, 6000);
            poll.postDelayed(new Runnable() {
                @Override
                public void run() {
                    checkConnection(false);
                }
            }, 15000);
        }
    }

    /** Moda göre doğru arka plan servisini başlatır / durdurur. */
    private void applyServices() {
        String mode = Config.mode(this);
        try {
            if ("child".equals(mode)) {
                startForegroundService(new Intent(this, UnlockService.class));
                stopService(new Intent(this, RelayService.class));
            } else if ("parent".equals(mode)) {
                stopService(new Intent(this, UnlockService.class));
                if (Config.usesLocalRelay(this)) {
                    startForegroundService(new Intent(this, RelayService.class));
                } else {
                    stopService(new Intent(this, RelayService.class));
                }
            }
        } catch (Exception ignored) {
        }
    }

    /** Bu telefonun Tailscale (100.x.y.z) adresleri. */
    private String myAddresses() {
        StringBuilder sb = new StringBuilder();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        String h = a.getHostAddress();
                        if (h != null && h.startsWith("100.")) {
                            sb.append("http://").append(h).append(":").append(RelayService.PORT).append("\n");
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return sb.toString();
    }

    private void buildActions() {
        actions.removeAllViews();
        String mode = Config.mode(this);
        if ("child".equals(mode)) {
            actions.addView(label("Çocuk telefonu için adımlar:"));
            actions.addView(btn("1) İzinleri ver (bildirim ve pil)", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    askPermissions();
                }
            }));
            actions.addView(btnPrimary("2) Ekran paylaşımını başlat", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startCapture();
                }
            }));
            actions.addView(btn("Ekran paylaşımını durdur", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    stopService(new Intent(MainActivity.this, CaptureService.class));
                    refresh();
                }
            }));
            actions.addView(btn("Bağlantıyı dene", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    checkConnection(false);
                }
            }));
            actions.addView(label("3) Telefon bağlantıyı koparmasın diye (özellikle Xiaomi/Redmi):"));
            actions.addView(btn("Pil kısıtlamasını kaldır", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    askBattery();
                }
            }));
            actions.addView(btn("Otomatik başlatma ekranını aç (Xiaomi)", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openAutostartSettings();
                }
            }));
            actions.addView(btn("Tailscale ayarlarını aç (pil/arka plan)", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openAppInfo(TailscaleHelper.PKG);
                }
            }));
            actions.addView(label("Önemli: bağlantının kopmaması için YUKARIDAKİ İKİ AYARI hem bu uygulama "
                    + "hem de Tailscale için yapman gerekiyor — \"Otomatik başlatma\" listesinde Tailscale'i de bul ve aç. "
                    + "Sonra: Son Uygulamalar ekranında hem bu uygulamayı hem Tailscale'i kilitle (kilit simgesi). "
                    + "Bu son adım ayarlardan otomatik açılamıyor, elle yapılması gerekiyor."));
        } else if ("parent".equals(mode)) {
            actions.addView(btn("İzinleri ver (bildirim ve pil)", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    askPermissions();
                }
            }));
            actions.addView(btnPrimary("Eşleştirme kodunu göster (QR)", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startActivity(new Intent(MainActivity.this, QrShowActivity.class));
                }
            }));
            actions.addView(btnPrimary("Cihazları gör (bağlı / değil)", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startActivity(new Intent(MainActivity.this, DevicesActivity.class));
                }
            }));
            actions.addView(btn("Bağlantıyı dene", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    checkConnection(false);
                }
            }));
            actions.addView(btn("Arama kayıtlarını gör", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startActivity(new Intent(MainActivity.this, CallLogActivity.class));
                }
            }));
            actions.addView(btn("Otomatik başlatma ekranını aç (Xiaomi)", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openAutostartSettings();
                }
            }));
            actions.addView(btn("Tailscale ayarlarını aç (pil/arka plan)", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openAppInfo(TailscaleHelper.PKG);
                }
            }));
            actions.addView(label("Bağlantı kopuyorsa bu telefonda da yukarıdaki iki ayarı yap ve Son "
                    + "Uygulamalar ekranında hem bu uygulamayı hem Tailscale'i kilitle — ikisi de her iki telefonda "
                    + "arka planda açık kalmalı."));
        } else {
            actions.addView(label("Önce yukarıdan ayarları doldurup Kaydet'e bas."));
        }
    }

    private void refresh() {
        String mode = Config.mode(this);
        if ("child".equals(mode)) {
            boolean sharing = CaptureService.running;
            setChip(sharing ? "Ekran paylaşımı açık" : "Ekran paylaşımı kapalı", sharing ? "green" : "gray");
            statusTv.setText("Kilit açılış bildirimi: açık" + (sharing ? "" : "\n(2. adımı yaparsan ekran paylaşımı da açılır)"));
        } else if ("parent".equals(mode)) {
            if (Config.usesLocalRelay(this)) {
                String addr = myAddresses();
                boolean up = RelayService.running;
                setChip(up ? "Sunucu çalışıyor" : "Sunucu başlatılıyor…", up ? "green" : "amber");
                statusTv.setText(addr.isEmpty()
                        ? "Tailscale bağlı görünmüyor; Tailscale uygulamasını açıp bağlan."
                        : "ÇOCUĞUN telefonuna yazacağın adres:\n" + addr);
            } else {
                setChip("Ebeveyn modu (harici sunucu)", "gray");
                statusTv.setText("\"Cihazları gör\" ile izle.");
            }
        } else {
            setChip("Ayar yok", "gray");
            statusTv.setText("Önce ayarları doldurup Kaydet'e bas.");
        }
    }

    private void askPermissions() {
        java.util.ArrayList<String> need = new java.util.ArrayList<String>();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if ("child".equals(Config.mode(this))) {
            if (checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.READ_CALL_LOG);
            }
            if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.READ_CONTACTS);
            }
        }
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_NOTIF);
        } else {
            askBattery();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIF) askBattery();
    }

    /** Xiaomi/MIUI'nin "Otomatik başlatma" izin ekranını doğrudan açmayı dener; bu telefon marka/ROM'a
     * özgü, resmi olmayan bir ekran olduğu için bulunamazsa genel uygulama bilgisi ekranına döner. */
    private void openAutostartSettings() {
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName("com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"));
            startActivity(i);
            Toast.makeText(this, "Açılan listede hem Dartex Aile Ekranı'nı hem Tailscale'i bul ve ikisini de aç.",
                    Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
                Toast.makeText(this, "Bu telefonda ayrı bir otomatik başlatma ekranı yok. "
                        + "Açılan sayfada izin/pil/arka plan ayarlarına bak.", Toast.LENGTH_LONG).show();
            } catch (Exception e2) {
                Toast.makeText(this, "Ayarlar açılamadı: " + e2.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    /** Verilen paketin (örn. Tailscale) uygulama bilgisi ekranını açar; oradan pil/arka plan izinleri
     * elle kontrol edilebilir. Kendi iznimiz olmayan bir uygulama için tek güvenilir genel yol budur. */
    private void openAppInfo(String pkg) {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)));
            Toast.makeText(this, "Açılan sayfada Pil > Kısıtlama yok seç ve diğer izinlere bak.",
                    Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Ayarlar açılamadı: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void askBattery() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (!pm.isIgnoringBatteryOptimizations(getPackageName())) {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } else {
            Toast.makeText(this, "İzinler tamam", Toast.LENGTH_SHORT).show();
        }
    }

    /** Google'ın kendi kod tarayıcısı: kamerayı Play Services yönetir, bizim iznimiz/kodumuz gerekmez,
     * cihaza özgü kamera çökmelerinden etkilenmez. İlk kullanımda tarayıcı modülünü indirmek için
     * birkaç saniye internet gerekebilir. */
    private void scanQr() {
        GmsBarcodeScannerOptions options = new GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build();
        GmsBarcodeScanner scanner = GmsBarcodeScanning.getClient(this, options);
        scanner.startScan()
                .addOnSuccessListener(new OnSuccessListener<Barcode>() {
                    @Override
                    public void onSuccess(Barcode barcode) {
                        String raw = barcode.getRawValue();
                        if (raw != null) applyScanned(raw);
                    }
                })
                .addOnCanceledListener(new OnCanceledListener() {
                    @Override
                    public void onCanceled() {
                        // kullanıcı taramayı iptal etti
                    }
                })
                .addOnFailureListener(new OnFailureListener() {
                    @Override
                    public void onFailure(Exception e) {
                        Toast.makeText(MainActivity.this, "QR tarama başarısız: " + e.getMessage()
                                + "\nAdres/anahtarı elle de yazabilirsin.", Toast.LENGTH_LONG).show();
                    }
                });
    }

    /** QR'dan okunan {"addr":...,"key":...,"tskey":...} ile alanları doldurur, ÇOCUĞUN telefonu seçer, kaydeder
     * ve varsa Tailscale'i otomatik indirir / erişim koduyla ağa katmayı dener. */
    private void applyScanned(String text) {
        try {
            JSONObject o = new JSONObject(text);
            String addr = o.optString("addr", "");
            String key = o.optString("key", "");
            String tsKey = o.optString("tskey", "");
            if (addr.isEmpty() || key.isEmpty()) throw new Exception("eksik alan");
            serverEt.setText(addr);
            keyEt.setText(key);
            childRb.setChecked(true);
            parentRb.setChecked(false);
            save();
            Toast.makeText(this, "QR okundu, ayarlar dolduruldu. Şimdi izinleri ver.", Toast.LENGTH_LONG).show();
            handleTailscaleFromQr(tsKey);
        } catch (Exception e) {
            Toast.makeText(this, "Bu QR kod tanınmadı. Diğer telefonda \"Eşleştirme kodunu göster\" ekranındaki kodu okut.",
                    Toast.LENGTH_LONG).show();
        }
    }

    /** Tailscale kurulu değilse Play Store'u açar; kuruluysa (ya da kurulduktan sonra) erişim koduyla
     * hesaba girmeden ağa katılmayı dener. Kod yoksa hiçbir şey yapmaz, kullanıcı elle giriş yapar. */
    private void handleTailscaleFromQr(String tsKey) {
        if (!TailscaleHelper.isInstalled(this)) {
            if (!tsKey.isEmpty()) {
                Config.setPendingTsAuthKey(this, tsKey);
                Toast.makeText(this, "Tailscale kuruluyor, kurulumu bitirip bu uygulamaya geri dön.", Toast.LENGTH_LONG).show();
            }
            TailscaleHelper.openOrInstall(this);
        } else if (!tsKey.isEmpty()) {
            TailscaleHelper.tryJoinWithAuthKey(this, tsKey);
            Toast.makeText(this, "Tailscale ağına otomatik katılım denendi. Bir dakika içinde bağlanmazsa "
                    + "Tailscale'i aç ve aynı hesapla elle giriş yap.", Toast.LENGTH_LONG).show();
        }
    }

    private void startCapture() {
        MediaProjectionManager m = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        startActivityForResult(m.createScreenCaptureIntent(), REQ_CAPTURE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                Intent i = new Intent(this, CaptureService.class);
                i.putExtra(CaptureService.EXTRA_CODE, resultCode);
                i.putExtra(CaptureService.EXTRA_DATA, data);
                startForegroundService(i);
                Toast.makeText(this, "Ekran paylaşımı başladı", Toast.LENGTH_SHORT).show();
                statusTv.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        refresh();
                    }
                }, 800);
            } else {
                Toast.makeText(this, "İzin verilmedi", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void showLastCrash() {
        String log = CrashHandler.readLast(this);
        if (log == null || log.trim().isEmpty()) {
            Toast.makeText(this, "Kayıtlı bir hata yok.", Toast.LENGTH_SHORT).show();
            return;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle("Son hata")
                .setMessage(log)
                .setPositiveButton("Kopyala", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        android.content.ClipboardManager cm =
                                (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("hata", CrashHandler.readLast(MainActivity.this)));
                        Toast.makeText(MainActivity.this, "Kopyalandı, Claude'a yapıştırabilirsin.", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Kapat", null)
                .show();
    }

    /** Sunucuya /status ile bağlanmayı dener, durumu rozette ve metinde gösterir.
     * auto=true ise otomatik (periyodik) kontrol; sadece ebeveyn-çocuk geçişinde Toast gösterir. */
    private void checkConnection(final boolean auto) {
        if (!auto) setChip("Bağlantı deneniyor…", "amber");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String msg;
                String chipText;
                String chipKind;
                boolean childOnline = false;
                try {
                    JSONObject o = new JSONObject(Net.get(MainActivity.this, "/status", 8000));
                    String last = o.optString("last_unlock", "");
                    childOnline = o.optBoolean("child_online");
                    msg = "Sunucu tamam.\nSon açılış: " + (last.isEmpty() ? "henüz yok" : last);
                    chipText = childOnline ? "Çocuğun telefonu bağlı" : "Sunucu açık, çocuk henüz bağlı değil";
                    chipKind = childOnline ? "green" : "amber";
                } catch (Exception e) {
                    msg = "Bağlanılamadı: " + e.getMessage() + "\n(Adres ve anahtarı kontrol et)";
                    chipText = "Bağlanamadı";
                    chipKind = "red";
                }
                final String m = msg, ct = chipText, ck = chipKind;
                final boolean online = childOnline;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setChip(ct, ck);
                        statusTv.setText(m);
                        if (auto && "parent".equals(Config.mode(MainActivity.this))
                                && online && !lastChildOnline) {
                            Toast.makeText(MainActivity.this, "Çocuğun telefonu bağlandı!", Toast.LENGTH_SHORT).show();
                        }
                        lastChildOnline = online;
                    }
                });
            }
        }).start();
    }
}
