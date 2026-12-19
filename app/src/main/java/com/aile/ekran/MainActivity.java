package com.aile.ekran;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/**
 * Ana ekran. Üç hâli var:
 *  - Mod seçilmemiş: "Bu telefon kimin?" (ÇOCUĞUN / BENİM)
 *  - Çocuk telefonu: bağlantı durumu (sorun varsa tam olarak NE olduğu ve düzeltme düğmesi), ekran paylaşımı
 *  - Ebeveyn telefonu: eşleştirme kodu (tüm çocuk telefonlarına AYNI kod), bağlı telefonlar listesi, hepsini izle
 *
 * Eskiden çocuk telefonlarına adres ve anahtar ayrı ayrı elle yazılıyordu; her telefona farklı anahtar
 * ya da telefonun kendi adresi yazılınca hiçbiri bağlanamıyordu. Artık tek bir "eşleştirme kodu" var.
 */
public class MainActivity extends Activity {
    static final String EXTRA_RESTART_CAPTURE = "restart_capture";

    private static final int REQ_CAPTURE = 100;
    private static final int REQ_PERMS = 101;
    private static final int REQ_SCAN = 102;

    private LinearLayout root;
    private boolean childSetupOpen = false;
    private String pendingTsKey = "";
    private boolean askedNotif = false;

    // çocuk telefonunda uygulama girişi kilidi (ebeveyn PIN'i belirlendiyse)
    private boolean unlocked = false;
    private long leftAt = 0;
    private static final long RELOCK_MS = 60000;

    // çocuk kurulum alanları
    private EditText nameEt, codeEt;

    // durum
    private LinearLayout chip;
    private TextView statusTv;
    private LinearLayout fixBox;
    private String lastFixState = "";

    // ebeveyn
    private LinearLayout devList;
    private String lastListSig = "";
    private String lastParentIp = null;
    private final HashSet<String> knownOnline = new HashSet<String>();
    private final ArrayList<String> allNames = new ArrayList<String>();
    private final ArrayList<String> onlineNames = new ArrayList<String>();

    private final Handler poll = new Handler(Looper.getMainLooper());
    private volatile boolean ticking = false;
    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            tick();
            poll.postDelayed(this, "parent".equals(Config.mode(MainActivity.this)) ? 4000 : 8000);
        }
    };

    // ------------------------------------------------------------------ görsel yardımcılar

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private int color(int id) {
        return getResources().getColor(id);
    }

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

    private TextView title(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color(R.color.text_primary));
        t.setTextSize(17);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setPadding(0, 0, 0, dp(8));
        return t;
    }

    private TextView label(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color(R.color.text_secondary));
        t.setTextSize(14);
        t.setPadding(0, dp(8), 0, dp(4));
        return t;
    }

    private TextView warn(String s) {
        TextView t = label(s);
        t.setTextColor(color(R.color.status_red));
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        return t;
    }

    private Button btn(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setBackgroundResource(R.drawable.bg_button_secondary);
        b.setTextColor(color(R.color.primary));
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
        b.setTextColor(color(R.color.text_on_primary));
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        return b;
    }

    private EditText input(String hint) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setHint(hint);
        e.setTextSize(18);
        return e;
    }

    private int dotRes(String kind) {
        if ("green".equals(kind)) return R.drawable.dot_green;
        if ("red".equals(kind)) return R.drawable.dot_red;
        if ("amber".equals(kind)) return R.drawable.dot_amber;
        return R.drawable.dot_gray;
    }

    private int pillRes(String kind) {
        if ("green".equals(kind)) return R.drawable.bg_status_green;
        if ("red".equals(kind)) return R.drawable.bg_status_red;
        if ("amber".equals(kind)) return R.drawable.bg_status_amber;
        return R.drawable.bg_status_gray;
    }

    /** Durum rozeti. kind: green / amber / red / gray */
    private void setChip(String text, String kind) {
        if (chip == null) return;
        chip.removeAllViews();
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(12), dp(10), dp(12), dp(10));
        chip.setBackgroundResource(pillRes(kind));
        View dot = new View(this);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(12), dp(12));
        dlp.rightMargin = dp(10);
        dot.setLayoutParams(dlp);
        dot.setBackgroundResource(dotRes(kind));
        chip.addView(dot);
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(15);
        tv.setTypeface(tv.getTypeface(), android.graphics.Typeface.BOLD);
        tv.setTextColor(color(R.color.text_primary));
        chip.addView(tv);
    }

    private SharedPreferences ui() {
        return getSharedPreferences("ui", MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ yaşam döngüsü

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);

        // dartextools.com sürüm/erişim kontrolü (site yoksa sessizce atlanır)
        UpdateChecker.check(this);
        // Bekçi alarmı: servis arka planda öldüyse birkaç dakika içinde kendini yeniden başlatır
        KeepAlive.schedule(this);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(color(R.color.primary));
        header.setPadding(dp(20), dp(22), dp(20), dp(22));
        TextView t = new TextView(this);
        t.setText("Dartex Aile Ekranı");
        t.setTextSize(20);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setTextColor(color(R.color.text_on_primary));
        header.addView(t);
        outer.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        ScrollView sv = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));
        sv.addView(root);
        outer.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(outer);

        rebuild();
        applyServices();
        maybeRestartCapture(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        maybeRestartCapture(intent);
    }

    /** "Ekran paylaşımı durdu" uyarısına dokununca buraya gelir: çocuk modundaysa paylaşımı yeniden başlat. */
    private void maybeRestartCapture(Intent intent) {
        if (intent != null && intent.getBooleanExtra(EXTRA_RESTART_CAPTURE, false)
                && "child".equals(Config.mode(this)) && !CaptureService.running) {
            intent.removeExtra(EXTRA_RESTART_CAPTURE);
            startCapture();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyServices();
        checkPendingTailscaleJoin();
        rebuild();
        if ("parent".equals(Config.mode(this)) && !askedNotif) {
            askedNotif = true;
            askNotificationOnly();
        }
        poll.removeCallbacks(pollRunnable);
        poll.post(pollRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        poll.removeCallbacks(pollRunnable);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!isChangingConfigurations()) leftAt = System.currentTimeMillis();
    }

    @Override
    protected void onStart() {
        super.onStart();
        // Uygulamadan çıkıp 1 dakikadan uzun süre sonra dönülürse PIN yeniden sorulur.
        if (unlocked && leftAt > 0 && System.currentTimeMillis() - leftAt > RELOCK_MS) unlocked = false;
    }

    // ------------------------------------------------------------------ ekranı kur

    private void rebuild() {
        root.removeAllViews();
        chip = null;
        statusTv = null;
        fixBox = null;
        devList = null;
        lastFixState = "";
        lastListSig = "";
        String mode = Config.mode(this);
        if (needsLock()) {
            buildLock();
            return;
        }
        if ("parent".equals(mode)) {
            buildParent();
        } else if ("child".equals(mode) && !childSetupOpen) {
            buildChild();
        } else if (childSetupOpen) {
            buildChildSetup();
        } else {
            buildChooser();
        }
        buildFooter();
    }

    /** Çocuk telefonunda ebeveyn PIN'i varsa uygulamaya girmek için PIN gerekir. */
    private boolean needsLock() {
        return "child".equals(Config.mode(this)) && Config.hasPin(this) && !unlocked;
    }

    private String lockWait(long sec) {
        return sec >= 60 ? ((sec + 59) / 60) + " dakika" : sec + " saniye";
    }

    private void buildLock() {
        LinearLayout c = card();
        c.addView(title("Uygulama kilitli"));
        c.addView(label("Girmek için ebeveyn PIN'i gerekir."));
        final EditText e = input("PIN");
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        c.addView(e);
        final TextView msg = label("");
        c.addView(msg);
        long left = Config.pinLockLeftSec(this);
        if (left > 0) msg.setText("Çok fazla yanlış deneme. " + lockWait(left) + " sonra tekrar dene.");
        c.addView(btnPrimary("Aç", v -> {
            if (Config.tryPin(this, e.getText().toString())) {
                unlocked = true;
                leftAt = 0;
                rebuild();
                poll.removeCallbacks(pollRunnable);
                poll.post(pollRunnable);
            } else {
                long l = Config.pinLockLeftSec(this);
                msg.setText(l > 0 ? "5 yanlış deneme. " + lockWait(l) + " sonra tekrar dene." : "PIN yanlış");
                e.setText("");
            }
        }));
        root.addView(c);

        // PIN istemeyen tek şey: ekran paylaşımını başlatmak (çocuğun yapması gereken şey bu).
        LinearLayout sc = card();
        sc.addView(title("Ekran paylaşımı"));
        if (CaptureService.running) {
            sc.addView(label("Açık."));
        } else {
            sc.addView(warn("Kapalı — ebeveyn bu telefonun ekranını göremez."));
            sc.addView(btnPrimary("Ekran paylaşımını başlat", v -> startCapture()));
        }
        root.addView(sc);
    }

    private void buildChooser() {
        LinearLayout c = card();
        c.addView(title("Bu telefon kimin?"));
        c.addView(label("Önce bunu seç. İzlenecek her çocuk telefonunda \"ÇOCUĞUN telefonu\", "
                + "senin telefonunda \"BENİM telefonum\" seçilir."));
        c.addView(btnPrimary("ÇOCUĞUN telefonu (izlenecek)", v -> {
            childSetupOpen = true;
            rebuild();
        }));
        c.addView(btnPrimary("BENİM telefonum (ebeveyn — izleyen)", v -> becomeParent()));
        root.addView(c);
    }

    private void becomeParent() {
        String key = Config.key(this);
        if (key.isEmpty()) key = Pairing.newKey();
        Config.save(this, Config.LOCAL, key, "parent");
        childSetupOpen = false;
        applyServices();
        KeepAlive.schedule(this);
        askNotificationOnly();
        rebuild();
        poll.removeCallbacks(pollRunnable);
        poll.post(pollRunnable);
    }

    // ---------------- çocuk: kurulum

    private void buildChildSetup() {
        LinearLayout c = card();
        c.addView(title("Çocuk telefonu kurulumu"));

        if (Pairing.tailscaleIps().isEmpty()) {
            c.addView(warn("Bu telefonda Tailscale bağlı değil. Sorun değil: ebeveyn telefonuyla AYNI Wi-Fi'dayken "
                    + "yine bağlanır. Evden çıkınca da bağlı kalsın istiyorsan Tailscale'i bağla."));
            c.addView(btn("Tailscale'i Google girişi olmadan bağla (Family Link için)", v -> showTailscaleNoLoginHelp()));
        }

        c.addView(label("1) Bu telefona bir isim ver (her çocuk telefonuna FARKLI isim):"));
        nameEt = input("örn. Ahmet'in telefonu");
        nameEt.setText(Config.savedDeviceName(this));
        c.addView(nameEt);

        c.addView(label("2) Ebeveyn telefonunda görünen eşleştirme kodunu QR ile okut ya da aynen yaz:"));
        c.addView(btnPrimary("QR okut", v -> scanQr()));
        codeEt = input("örn. 96.73.23-482913");
        codeEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        if ("child".equals(Config.mode(this))) {
            String ip = Pairing.ipOfServer(Config.server(this));
            if (!ip.isEmpty() && !Config.key(this).isEmpty()) {
                codeEt.setText(Pairing.makeCode(ip, Config.key(this)));
            }
        }
        c.addView(codeEt);

        c.addView(btnPrimary("Bağlan", v -> connectChild()));
        if ("child".equals(Config.mode(this))) {
            c.addView(btn("Vazgeç", v -> {
                childSetupOpen = false;
                rebuild();
            }));
        }
        root.addView(c);
    }

    private void connectChild() {
        String name = nameEt.getText().toString().trim();
        if (name.isEmpty()) {
            Toast.makeText(this, "Önce bu telefona bir isim yaz (örn. Ahmet'in telefonu)", Toast.LENGTH_LONG).show();
            nameEt.requestFocus();
            return;
        }
        String[] parsed = Pairing.parseCode(codeEt.getText().toString());
        if (parsed == null) {
            Toast.makeText(this, "Kod geçersiz. Ebeveyn telefonunda görünen kodu aynen yaz "
                    + "(örn. 96.73.23-482913) ya da QR okut.", Toast.LENGTH_LONG).show();
            codeEt.requestFocus();
            return;
        }
        String ip = Pairing.ipOfServer(parsed[0]);
        if (Pairing.tailscaleIps().contains(ip) || Pairing.lanIps().contains(ip)) {
            Toast.makeText(this, "Bu kod BU telefonun kendi adresi! EBEVEYN telefonunda görünen kodu gir.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Config.setDeviceName(this, name);
        Config.save(this, parsed[0], parsed[1], "child");
        if (!pendingTsKey.isEmpty()) {
            Config.setTsAuthKey(this, pendingTsKey);
            handleTailscaleFromQr(pendingTsKey);
            pendingTsKey = "";
        }
        childSetupOpen = false;
        applyServices();
        KeepAlive.schedule(this);
        rebuild();
        Toast.makeText(this, "Kaydedildi, bağlantı kontrol ediliyor…", Toast.LENGTH_SHORT).show();
        poll.removeCallbacks(pollRunnable);
        poll.post(pollRunnable);
        askPermissions();
    }

    // ---------------- çocuk: çalışırken

    private void buildChild() {
        if (Config.forceShare(this) && !android.provider.Settings.canDrawOverlays(this)) {
            LinearLayout gw = card();
            gw.addView(warn("Zorunlu mod için bir izin eksik: \"Diğer uygulamaların üzerinde göster\". "
                    + "Bu izin verilmezse ekran paylaşımı kapanınca telefon engellenmez."));
            gw.addView(btnPrimary("Bu izni ver", v -> {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    Toast.makeText(this, "Ayar açılamadı: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            }));
            root.addView(gw);
        }
        LinearLayout s = card();
        s.addView(title("Durum"));
        chip = new LinearLayout(this);
        s.addView(chip);
        statusTv = label("");
        s.addView(statusTv);
        fixBox = new LinearLayout(this);
        fixBox.setOrientation(LinearLayout.VERTICAL);
        s.addView(fixBox);
        setChip("Kontrol ediliyor…", "amber");
        root.addView(s);

        LinearLayout sc = card();
        sc.addView(title("Ekran paylaşımı"));
        if (CaptureService.running) {
            sc.addView(label("Açık — ebeveyn bu telefonun ekranını izleyebilir.\n\nPaylaşım açıkken bu "
                    + "telefonun ekranı kendiliğinden kapanmaz (kapanıp kilitlenirse Android paylaşımı "
                    + "durduruyordu). Bu yüzden telefonu şarjda tutmak iyi olur. Güç tuşuyla elle "
                    + "kilitlersen paylaşım durur; o zaman ekrandaki bildirime dokunarak tek seferde geri açarsın."));
            if (!Config.hasPin(this)) {
                sc.addView(label("Durdurma düğmesi kapalı. (Ebeveyn telefonundan PIN belirlenince PIN ile durdurulabilir.)"));
            } else {
                sc.addView(btn("Ekran paylaşımını durdur (ebeveyn PIN'i ister)", v -> askPin(() -> {
                    CaptureService.userStopped = true;
                    stopService(new Intent(this, CaptureService.class));
                    poll.postDelayed(this::rebuild, 600);
                })));
            }
        } else {
            sc.addView(warn("Kapalı — ebeveyn bu telefonun ekranını göremez."));
            sc.addView(btnPrimary("Ekran paylaşımını başlat", v -> startCapture()));
            sc.addView(label("Açılan pencerede \"Tüm ekran\"ı seçip başlat. Telefon yeniden açılırsa "
                    + "bu adımı tekrarlamak gerekir (Android güvenlik kuralı)."));
        }
        root.addView(sc);

        LinearLayout info = card();
        info.addView(title("Eşleştirme"));
        info.addView(label("Bu telefonun adı: " + Config.deviceName(this)
                + "\nEbeveyn telefonu: " + Pairing.ipOfServer(Config.server(this))));
        info.addView(btn("Yeniden eşleştir (kodu / ismi değiştir)", v -> guarded(() -> {
            childSetupOpen = true;
            rebuild();
        })));
        root.addView(info);

        LinearLayout pinCard = card();
        pinCard.addView(title("Ebeveyn PIN'i"));
        if (Config.hasPin(this)) {
            pinCard.addView(label("PIN ebeveyn telefonundan geldi. Uygulamaya girmek, ekran paylaşımını durdurmak, "
                    + "yeniden eşleştirmek, baştan kurmak ve zorunlu modu kapatmak bu PIN ile korunuyor. "
                    + "Değiştirmek ya da kaldırmak için ebeveyn telefonunu kullan."));
            pinCard.addView(btn("Uygulamayı şimdi kilitle", v -> {
                unlocked = false;
                rebuild();
            }));
        } else {
            pinCard.addView(label("Ebeveyn henüz PIN belirlemedi. PIN, ebeveyn telefonundaki uygulamadan bir kez "
                    + "belirlenir ve bütün çocuk telefonlarına kendiliğinden gelir; burada girilmez."));
        }
        root.addView(pinCard);

        LinearLayout force = card();
        force.addView(title("Zorunlu paylaşım modu"));
        force.addView(label("Açıkken: ekran paylaşımı kapanırsa (kilit, yeniden başlatma vb.) tablet açılınca "
                + "tam ekran bir engel çıkar ve çocuk ekran paylaşımını başlatmadan tableti kullanamaz. "
                + "Çocuk mecbur kalıp paylaşımı açar.\n\nNot: Bunun için \"Diğer uygulamaların üzerinde göster\" "
                + "izni gerekir. Teknik bilen büyük bir çocuk ayarlardan kapatabilir; %100 engel değildir."));
        boolean canOverlay = android.provider.Settings.canDrawOverlays(this);
        boolean forceOn = Config.forceShare(this);
        if (!canOverlay) {
            force.addView(warn("Önce \"Diğer uygulamaların üzerinde göster\" iznini ver, yoksa bu mod çalışmaz."));
            force.addView(btn("Bu izni ver", v -> {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    Toast.makeText(this, "Ayar açılamadı: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            }));
        }
        force.addView(btnPrimary(forceOn ? "Zorunlu modu KAPAT" : "Zorunlu modu AÇ", v -> {
            if (Config.forceShare(this)) {
                guarded(() -> {
                    Config.setForceShare(this, false);
                    Toast.makeText(this, "Zorunlu mod kapatıldı", Toast.LENGTH_SHORT).show();
                    rebuild();
                });
                return;
            }
            boolean now = !Config.forceShare(this);
            if (now && !android.provider.Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Önce yukarıdaki izni ver.", Toast.LENGTH_LONG).show();
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception ignored) {
                }
                return;
            }
            Config.setForceShare(this, now);
            Toast.makeText(this, now ? "Zorunlu mod açıldı" : "Zorunlu mod kapatıldı", Toast.LENGTH_SHORT).show();
            rebuild();
        }));
        force.addView(label(forceOn ? "Durum: AÇIK" : "Durum: kapalı"));
        root.addView(force);

        buildStabilityCard();
    }

    private void buildStabilityCard() {
        LinearLayout k = card();
        k.addView(title("Bağlantı kopmasın (bir kere yap)"));
        k.addView(btn("İzinleri ver (bildirim, arama kaydı, pil)", v -> askPermissions()));
        k.addView(btn("Pil kısıtlamasını kaldır", v -> askBattery()));
        k.addView(btn("Otomatik başlatma ekranını aç (Xiaomi/Poco)", v -> openAutostartSettings()));
        k.addView(btnPrimary("Tailscale'i \"her zaman açık\" yap", v -> showAlwaysOnVpnHelp()));
        k.addView(btn("Tailscale pil / arka plan ayarları", v -> openAppInfo(TailscaleHelper.PKG)));
        k.addView(label("Son olarak: Son Uygulamalar ekranında hem bu uygulamayı hem Tailscale'i kilitle "
                + "(karta uzun bas → kilit simgesi). Bu son adım otomatik yapılamıyor."));
        root.addView(k);
    }

    // ---------------- ebeveyn

    private void buildParent() {
        List<String> ts = Pairing.tailscaleIps();
        String codeIp = Pairing.codeIp();
        lastParentIp = codeIp;

        LinearLayout code = card();
        code.addView(title("Eşleştirme kodu"));
        if (ts.isEmpty()) {
            code.addView(warn("Tailscale bu telefonda kapalı: çocuk telefonları şu an sadece AYNI Wi-Fi'dayken "
                    + "bağlanabilir. Uygulama Tailscale'i kendisi açmayı deniyor."));
            code.addView(btn("Tailscale'i aç", v -> TailscaleHelper.openOrInstall(this)));
        }
        if (codeIp.isEmpty()) {
            code.addView(warn("Bu telefon ne Wi-Fi'a ne Tailscale'e bağlı. Birine bağlanınca kod burada görünecek."));
        } else {
            final String c = Pairing.makeCode(codeIp, Config.key(this));
            TextView big = new TextView(this);
            big.setText(c);
            big.setTextSize(30);
            big.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
            big.setTextColor(color(R.color.primary));
            big.setGravity(Gravity.CENTER);
            big.setPadding(0, dp(8), 0, dp(8));
            big.setBackgroundResource(R.drawable.bg_status_gray);
            big.setOnLongClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("kod", c));
                Toast.makeText(this, "Kod kopyalandı", Toast.LENGTH_SHORT).show();
                return true;
            });
            code.addView(big);
            code.addView(label("Her çocuk telefonunda: Dartex Aile Ekranı → \"ÇOCUĞUN telefonu\" → "
                    + "bu kodu yaz ya da QR okut. Bütün çocuk telefonlarında AYNI kod kullanılır, "
                    + "sadece her birine farklı isim verilir."));
            code.addView(btnPrimary("QR kodu göster", v ->
                    startActivity(new Intent(this, QrShowActivity.class))));
            code.addView(btn("Kodu mesajla gönder", v -> {
                Intent s = new Intent(Intent.ACTION_SEND);
                s.setType("text/plain");
                s.putExtra(Intent.EXTRA_TEXT, "Dartex Aile Ekranı eşleştirme kodu: " + c);
                startActivity(Intent.createChooser(s, "Kodu gönder"));
            }));
        }
        root.addView(code);

        LinearLayout ph = card();
        ph.addView(title("Telefonlar"));
        chip = new LinearLayout(this);
        ph.addView(chip);
        setChip("Kontrol ediliyor…", "amber");
        devList = new LinearLayout(this);
        devList.setOrientation(LinearLayout.VERTICAL);
        ph.addView(devList);
        ph.addView(btnPrimary("Hepsini birlikte izle", v -> watchAll()));
        ph.addView(label("Bir telefona dokun: o telefonun ekranı açılır. Uzun bas: listeden kaldır."));
        root.addView(ph);

        buildParentPinCard();

        LinearLayout other = card();
        other.addView(title("Diğer"));
        other.addView(btn("Arama kayıtlarını gör", v ->
                startActivity(new Intent(this, CallLogActivity.class))));
        root.addView(other);

        buildStabilityCard();
    }

    /** Ebeveyn PIN'i: burada bir kez belirlenir, bağlı bütün çocuk telefonlarına kendiliğinden gider. */
    private void buildParentPinCard() {
        LinearLayout pc = card();
        pc.addView(title("Ebeveyn PIN'i (bütün çocuk telefonları)"));
        if (!Config.hasPin(this)) {
            pc.addView(label("PIN'i buradan bir kez belirle (4-8 rakam). Bağlı bütün çocuk telefonlarına "
                    + "birkaç saniyede kendiliğinden gider; hiçbirini tek tek açmana gerek yok. Belirlenince "
                    + "çocuk telefonlarında uygulamaya girmek, ekran paylaşımını durdurmak, yeniden eşleştirmek, "
                    + "baştan kurmak ve zorunlu modu kapatmak bu PIN'i ister. PIN'i çocuk bilmemeli."));
            final EditText pinEt = input("PIN (4-8 rakam)");
            pinEt.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
            pc.addView(pinEt);
            pc.addView(btnPrimary("PIN'i belirle ve gönder", v -> {
                String p = pinEt.getText().toString().trim();
                if (p.length() < 4 || p.length() > 8) {
                    Toast.makeText(this, "PIN 4 ile 8 rakam arasında olmalı", Toast.LENGTH_LONG).show();
                    return;
                }
                Config.setParentPin(this, p);
                Toast.makeText(this, "PIN belirlendi, telefonlara gönderiliyor", Toast.LENGTH_SHORT).show();
                rebuild();
            }));
        } else {
            pc.addView(label("PIN belirlendi ve çocuk telefonlarına gönderiliyor. Hangi telefona ulaştığı "
                    + "yukarıdaki \"Telefonlar\" listesinde yazar. Çocuk telefonu kapalı/dışarıdaysa, açılıp "
                    + "bağlanınca PIN'i alır."));
            final EditText newEt = input("Yeni PIN (4-8 rakam)");
            newEt.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
            pc.addView(newEt);
            pc.addView(btnPrimary("PIN'i değiştir ve gönder", v -> {
                String p = newEt.getText().toString().trim();
                if (p.length() < 4 || p.length() > 8) {
                    Toast.makeText(this, "PIN 4 ile 8 rakam arasında olmalı", Toast.LENGTH_LONG).show();
                    return;
                }
                Config.setParentPin(this, p);
                Toast.makeText(this, "Yeni PIN belirlendi, telefonlara gönderiliyor", Toast.LENGTH_SHORT).show();
                rebuild();
            }));
            pc.addView(btn("PIN'i göster", v -> new AlertDialog.Builder(this)
                    .setTitle("Ebeveyn PIN'i")
                    .setMessage(Config.parentPin(this))
                    .setPositiveButton("Tamam", null)
                    .show()));
            pc.addView(btn("PIN'i kaldır (kilitler kalkar)", v -> new AlertDialog.Builder(this)
                    .setTitle("PIN kaldırılsın mı?")
                    .setMessage("Bütün çocuk telefonlarında uygulama kilidi ve PIN istemeleri kalkar.")
                    .setPositiveButton("Kaldır", (d, w) -> {
                        Config.setParentPin(this, "");
                        rebuild();
                    })
                    .setNegativeButton("Vazgeç", null)
                    .show()));
        }
        root.addView(pc);
    }

    private void watchAll() {
        ArrayList<String> list = new ArrayList<String>(onlineNames.isEmpty() ? allNames : onlineNames);
        if (list.isEmpty()) {
            Toast.makeText(this, "Henüz bağlanan telefon yok", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(this, ViewerActivity.class);
        i.putExtra(ViewerActivity.EXTRA_DEVICES, list.toArray(new String[0]));
        startActivity(i);
    }

    private void buildFooter() {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        f.setPadding(dp(4), dp(4), dp(4), dp(24));
        if (!Config.mode(this).isEmpty() || childSetupOpen) {
            TextView reset = label("Modu değiştir / baştan kur");
            reset.setOnClickListener(v -> guarded(this::confirmReset));
            f.addView(reset);
        }
        TextView crash = label("Son hatayı göster / kopyala");
        crash.setTextSize(12);
        crash.setOnClickListener(v -> showLastCrash());
        f.addView(crash);
        root.addView(f);
    }

    /** Cocuk telefonunda PIN belirlendiyse, islemden once PIN sorar; yoksa dogrudan yapar. */
    private void guarded(Runnable r) {
        if ("child".equals(Config.mode(this)) && Config.hasPin(this)) askPin(r);
        else r.run();
    }

    private void askPin(final Runnable ok) {
        long left = Config.pinLockLeftSec(this);
        if (left > 0) {
            Toast.makeText(this, "Çok fazla yanlış deneme. " + lockWait(left) + " sonra tekrar dene.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new AlertDialog.Builder(this)
                .setTitle("Ebeveyn PIN'i")
                .setMessage("Bu işlem için ebeveyn PIN'i gerekir.")
                .setView(e)
                .setPositiveButton("Tamam", (d, w) -> {
                    if (Config.tryPin(this, e.getText().toString())) {
                        ok.run();
                    } else {
                        long l = Config.pinLockLeftSec(this);
                        Toast.makeText(this, l > 0 ? "5 yanlış deneme. " + lockWait(l) + " sonra tekrar dene."
                                : "PIN yanlış", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Vazgeç", null)
                .show();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle("Baştan kur")
                .setMessage("Bu telefonun ayarları silinip \"Bu telefon kimin?\" ekranına dönülecek."
                        + ("parent".equals(Config.mode(this))
                        ? "\n\nDİKKAT: Ebeveyn telefonunda yeni bir kod oluşur, bütün çocuk telefonlarını "
                        + "yeniden eşleştirmen gerekir." : ""))
                .setPositiveButton("Evet, baştan kur", (d, w) -> {
                    CaptureService.userStopped = true;
                    stopService(new Intent(this, CaptureService.class));
                    stopService(new Intent(this, UnlockService.class));
                    stopService(new Intent(this, RelayService.class));
                    Config.save(this, "", "", "");
                    childSetupOpen = false;
                    rebuild();
                })
                .setNegativeButton("Vazgeç", null)
                .show();
    }

    // ------------------------------------------------------------------ periyodik kontrol

    private void tick() {
        if (ticking) return;
        final String mode = Config.mode(this);
        if ("parent".equals(mode)) {
            ticking = true;
            new Thread(this::parentTick).start();
        } else if ("child".equals(mode) && !childSetupOpen && chip != null) {
            ticking = true;
            new Thread(this::childTick).start();
        }
    }

    private void childTick() {
        String kind, text, detail, fix;
        try {
            List<String> ts = Pairing.tailscaleIps();
            String serverIp = Pairing.ipOfServer(Config.server(this));
            if (ts.contains(serverIp) || Pairing.lanIps().contains(serverIp)) {
                kind = "red";
                text = "Yanlış kod girilmiş";
                detail = "Girilen adres BU telefonun kendi adresi. Ebeveyn telefonunda görünen kodu gir.";
                fix = "repair";
            } else {
                try {
                    Config.applyPingReply(this, Net.get(this, "/ping?pv=" + Config.pinTag(this), 7000));
                    kind = "green";
                    text = "Ebeveyn telefonuna bağlı";
                    if (Net.viaLan(this)) {
                        detail = "Ev Wi-Fi'ı üzerinden bağlı. Telefon açılınca ebeveyne bildirim gider."
                                + (ts.isEmpty() ? " Evden çıkınca da bağlı kalsın istersen Tailscale'i bağla." : "");
                        fix = ts.isEmpty() ? "tsnologin" : "";
                    } else {
                        detail = "Tailscale üzerinden bağlı (evde de dışarıda da çalışır). Telefon açılınca "
                                + "ebeveyne bildirim gider.";
                        fix = "";
                    }
                } catch (Net.HttpError e) {
                    kind = "red";
                    text = "Eşleştirme kodu yanlış";
                    detail = "Ebeveyn telefonu bu kodu kabul etmiyor. Ebeveyn telefonunda görünen kodu tekrar gir.";
                    fix = "repair";
                } catch (java.io.IOException e) {
                    kind = "red";
                    text = "Ebeveyn telefonuna ulaşılamıyor";
                    if (ts.isEmpty()) {
                        detail = "Bu telefonda Tailscale kapalı ve ebeveyn telefonu bu Wi-Fi'da bulunamadı. "
                                + "İkisi aynı Wi-Fi'da mı? Ebeveyn telefonunda Dartex Aile Ekranı açık mı?";
                        fix = "tsopen+tsnologin+repair";
                    } else {
                        detail = "Ebeveyn telefonunda Dartex Aile Ekranı ve Tailscale açık mı? İki telefon aynı "
                                + "Tailscale hesabında mı?";
                        fix = "repair";
                    }
                }
            }
        } catch (Exception e) {
            kind = "amber";
            text = "Kontrol edilemedi";
            detail = String.valueOf(e.getMessage());
            fix = "";
        }
        final String k = kind, t = text, d = detail, f = fix;
        runOnUiThread(() -> {
            ticking = false;
            if (chip == null) return;
            setChip(t, k);
            statusTv.setText(d);
            if (!f.equals(lastFixState)) {
                lastFixState = f;
                fixBox.removeAllViews();
                if (f.contains("repair")) {
                    fixBox.addView(btnPrimary("Kodu yeniden gir", v -> {
                        childSetupOpen = true;
                        rebuild();
                    }));
                }
                if (f.contains("tsopen")) {
                    fixBox.addView(btn("Tailscale'i aç", v -> TailscaleHelper.openOrInstall(this)));
                }
                if (f.contains("tsnologin")) {
                    fixBox.addView(btn("Tailscale'i Google girişi olmadan bağla", v -> showTailscaleNoLoginHelp()));
                }
            }
        });
    }

    private void parentTick() {
        JSONObject st = null;
        String err = null;
        try {
            st = new JSONObject(Net.get(this, "/status", 5000));
        } catch (Exception e) {
            err = String.valueOf(e.getMessage());
        }
        final JSONObject o = st;
        final String error = err;
        final String ip = Pairing.codeIp();
        TailscaleHelper.ensureConnected(this);
        runOnUiThread(() -> {
            ticking = false;
            if (lastParentIp != null && !ip.equals(lastParentIp)) {
                rebuild(); // Tailscale sonradan bağlandı / adres değişti: kodu güncelle
                return;
            }
            if (chip == null || devList == null) return;
            if (o == null) {
                setChip("Sunucu çalışmıyor — yeniden başlatılıyor", "red");
                applyServices();
                return;
            }
            renderDevices(o);
        });
    }

    private void renderDevices(JSONObject o) {
        JSONArray devs = o.optJSONArray("devices");
        JSONArray rej = o.optJSONArray("rejected");
        if (devs == null) devs = new JSONArray();
        if (rej == null) rej = new JSONArray();

        final boolean pinSet = o.optBoolean("pin_set");
        allNames.clear();
        onlineNames.clear();
        StringBuilder sig = new StringBuilder();
        HashSet<String> nowOnline = new HashSet<String>();
        for (int i = 0; i < devs.length(); i++) {
            JSONObject d = devs.optJSONObject(i);
            if (d == null) continue;
            String n = d.optString("name");
            allNames.add(n);
            boolean on = d.optBoolean("online");
            if (on) {
                onlineNames.add(n);
                nowOnline.add(n);
            }
            long ago = d.optLong("seen_ago", -1);
            sig.append(n).append(on).append(d.optBoolean("sharing")).append(d.optString("last_unlock")).append(d.optString("stop_why")).append(d.optInt("gate_ok", -1))
                    .append(pinSet).append(d.optBoolean("pin_ok"))
                    .append(on ? 0 : ago / 60).append('|');
        }
        for (int i = 0; i < rej.length(); i++) sig.append("R").append(rej.optString(i)).append('|');

        for (String n : nowOnline) {
            if (!knownOnline.contains(n) && !lastListSig.isEmpty()) {
                Toast.makeText(this, n + " bağlandı", Toast.LENGTH_SHORT).show();
            }
        }
        knownOnline.clear();
        knownOnline.addAll(nowOnline);

        int on = onlineNames.size();
        if (on > 0) setChip(on + " telefon bağlı", "green");
        else if (rej.length() > 0) setChip("Kodu yanlış girilmiş telefon var", "red");
        else if (devs.length() > 0) setChip("Şu an bağlı telefon yok", "gray");
        else setChip("Henüz hiç telefon bağlanmadı", "gray");

        String s = sig.toString();
        if (s.equals(lastListSig)) return;
        lastListSig = s.isEmpty() ? " " : s;

        devList.removeAllViews();
        for (int i = 0; i < rej.length(); i++) {
            String n = rej.optString(i);
            if (nowOnline.contains(n)) continue;
            devList.addView(deviceRow(n, "red", "KOD YANLIŞ — o telefonda \"Kodu yeniden gir\" deyip "
                    + "yukarıdaki kodu gir.", false));
        }
        for (int i = 0; i < devs.length(); i++) {
            JSONObject d = devs.optJSONObject(i);
            if (d == null) continue;
            String n = d.optString("name");
            boolean online = d.optBoolean("online");
            boolean sharing = d.optBoolean("sharing");
            String last = d.optString("last_unlock", "");
            String lastShort = last.length() >= 19 ? last.substring(11, 16) : last;
            String sub;
            if (online) {
                sub = "Bağlı · ekran paylaşımı " + (sharing ? "AÇIK" : "kapalı")
                        + (lastShort.isEmpty() ? "" : " · son açılış " + lastShort);
            } else {
                long ago = d.optLong("seen_ago", -1);
                String when = ago < 0 ? "" : (ago < 60 ? " (az önce görüldü)"
                        : ago < 3600 ? " (" + (ago / 60) + " dk önce görüldü)"
                        : " (" + (ago / 3600) + " sa önce görüldü)");
                sub = "Bağlı değil" + when;
            }
            String why = d.optString("stop_why", "");
            long stopAgo = d.optLong("stop_ago", -1);
            if (!why.isEmpty() && stopAgo >= 0 && stopAgo < 6 * 3600) {
                sub += "\nSon kapanma (" + (stopAgo < 60 ? "az önce" : stopAgo < 3600
                        ? (stopAgo / 60) + " dk önce" : (stopAgo / 3600) + " sa önce") + "): " + why;
            }
            if (pinSet) {
                sub += d.optBoolean("pin_ok") ? "\nPIN: bu telefona ulaştı"
                        : (online ? "\nPIN: henüz ulaşmadı (birkaç saniye bekle; gelmezse o telefonda uygulamayı "
                        + "bu sürüme güncelle)" : "\nPIN: telefon bağlanınca gider");
            }
            if (d.optInt("gate_ok", -1) == 0) {
                sub += "\n⚠ Zorunlu mod çalışmıyor (çocuk telefonunda \"Diğer uygulamaların üzerinde göster\" izni kapalı): "
                        + "paylaşım kapanınca telefon engellenmiyor.";
            }
            devList.addView(deviceRow(n, online ? "green" : "gray", sub, true));
        }
        if (devList.getChildCount() == 0) {
            devList.addView(label("Henüz bağlanan telefon yok. Çocuk telefonlarında uygulamayı açıp "
                    + "\"ÇOCUĞUN telefonu\" de ve yukarıdaki kodu gir."));
        }
    }

    private View deviceRow(final String name, String kind, String sub, boolean clickable) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(pillRes(kind));
        row.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        row.setLayoutParams(lp);

        View dot = new View(this);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(14), dp(14));
        dlp.rightMargin = dp(12);
        dot.setLayoutParams(dlp);
        dot.setBackgroundResource(dotRes(kind));
        row.addView(dot);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView n = new TextView(this);
        n.setText(name);
        n.setTextSize(16);
        n.setTypeface(n.getTypeface(), android.graphics.Typeface.BOLD);
        n.setTextColor(color(R.color.text_primary));
        col.addView(n);
        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextSize(13);
        s.setTextColor(color(R.color.text_secondary));
        col.addView(s);
        row.addView(col);

        if (clickable) {
            row.setOnClickListener(v -> {
                Intent i = new Intent(this, ViewerActivity.class);
                i.putExtra(ViewerActivity.EXTRA_DEVICE, name);
                startActivity(i);
            });
        }
        row.setOnLongClickListener(v -> {
            new AlertDialog.Builder(this)
                    .setTitle(name)
                    .setMessage("Bu telefon listeden kaldırılsın mı? (Tekrar bağlanırsa yine görünür.)")
                    .setPositiveButton("Kaldır", (d, w) -> forget(name))
                    .setNegativeButton("Vazgeç", null)
                    .show();
            return true;
        });
        return row;
    }

    private void forget(final String name) {
        new Thread(() -> {
            try {
                Net.post(this, "/forget?device=" + java.net.URLEncoder.encode(name, "UTF-8"),
                        "text/plain", new byte[0]);
            } catch (Exception ignored) {
            }
            runOnUiThread(() -> {
                lastListSig = "";
                tick();
            });
        }).start();
    }

    // ------------------------------------------------------------------ servisler

    private void applyServices() {
        String mode = Config.mode(this);
        try {
            if ("child".equals(mode)) {
                startForegroundService(new Intent(this, UnlockService.class));
                stopService(new Intent(this, RelayService.class));
            } else if ("parent".equals(mode)) {
                stopService(new Intent(this, UnlockService.class));
                startForegroundService(new Intent(this, RelayService.class));
            }
        } catch (Exception ignored) {
        }
    }

    private void checkPendingTailscaleJoin() {
        String pending = Config.pendingTsAuthKey(this);
        if (!pending.isEmpty() && TailscaleHelper.isInstalled(this)) {
            TailscaleHelper.tryJoinWithAuthKey(this, pending);
            Config.setPendingTsAuthKey(this, "");
            Toast.makeText(this, "Tailscale kuruldu, ağa otomatik katılım denendi.", Toast.LENGTH_LONG).show();
        }
    }

    private void handleTailscaleFromQr(String tsKey) {
        if (!TailscaleHelper.isInstalled(this)) {
            if (!tsKey.isEmpty()) {
                Config.setPendingTsAuthKey(this, tsKey);
                Toast.makeText(this, "Tailscale kuruluyor, kurulum bitince bu uygulamaya geri dön.",
                        Toast.LENGTH_LONG).show();
            }
            TailscaleHelper.openOrInstall(this);
        } else if (!tsKey.isEmpty()) {
            TailscaleHelper.tryJoinWithAuthKey(this, tsKey);
        }
    }

    // ------------------------------------------------------------------ QR

    private void scanQr() {
        // Google tarayıcısı bu telefonda daha önce çalışmadıysa doğrudan kendi tarayıcımızı aç.
        if (ui().getBoolean("gms_scan_failed", false)) {
            openOwnScanner();
            return;
        }
        try {
            GmsBarcodeScannerOptions options = new GmsBarcodeScannerOptions.Builder()
                    .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                    .build();
            GmsBarcodeScanning.getClient(this, options).startScan()
                    .addOnSuccessListener(b -> {
                        String raw = b.getRawValue();
                        if (raw != null) applyScanned(raw);
                    })
                    .addOnFailureListener(e -> {
                        ui().edit().putBoolean("gms_scan_failed", true).apply();
                        Toast.makeText(this, "Yedek tarayıcı açılıyor…", Toast.LENGTH_SHORT).show();
                        openOwnScanner();
                    });
        } catch (Exception e) {
            ui().edit().putBoolean("gms_scan_failed", true).apply();
            openOwnScanner();
        }
    }

    private void openOwnScanner() {
        startActivityForResult(new Intent(this, ScanActivity.class), REQ_SCAN);
    }

    /** QR içeriği: {"addr":...,"key":...,"tskey":...} ya da doğrudan eşleştirme kodu. */
    private void applyScanned(String text) {
        String code = null;
        String ts = "";
        try {
            JSONObject o = new JSONObject(text);
            String addr = o.optString("addr", "");
            String key = o.optString("key", "");
            ts = o.optString("tskey", "");
            String ip = Pairing.ipOfServer(addr);
            if (!ip.isEmpty() && !key.isEmpty()) code = Pairing.makeCode(ip, key);
        } catch (Exception e) {
            if (Pairing.parseCode(text) != null) code = text.trim();
        }
        if (code == null) {
            Toast.makeText(this, "Bu QR tanınmadı. Ebeveyn telefonunda \"QR kodu göster\" ekranındaki kodu okut.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        pendingTsKey = ts;
        String keepName = nameEt != null ? nameEt.getText().toString() : "";
        if (!childSetupOpen) {
            childSetupOpen = true;
            rebuild();
        }
        if (!keepName.isEmpty()) nameEt.setText(keepName);
        codeEt.setText(code);
        if (nameEt.getText().toString().trim().isEmpty()) {
            Toast.makeText(this, "QR okundu. Şimdi bu telefona bir isim yaz ve \"Bağlan\"a bas.",
                    Toast.LENGTH_LONG).show();
            nameEt.requestFocus();
        } else {
            connectChild();
        }
    }

    // ------------------------------------------------------------------ ekran paylaşımı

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
                poll.postDelayed(this::rebuild, 900);
            } else {
                Toast.makeText(this, "İzin verilmedi", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_SCAN && resultCode == RESULT_OK && data != null) {
            String r = data.getStringExtra(ScanActivity.EXTRA_RESULT);
            if (r != null) applyScanned(r);
        }
    }

    // ------------------------------------------------------------------ izinler / ayarlar

    private void askNotificationOnly() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_PERMS + 50);
        }
    }

    private void askPermissions() {
        ArrayList<String> need = new ArrayList<String>();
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
            requestPermissions(need.toArray(new String[0]), REQ_PERMS);
        } else {
            askBattery();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS) {
            applyServices(); // arama kaydı izni yeni verildiyse servis yakalasın
            askBattery();
        }
    }

    private void askBattery() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (!pm.isIgnoringBatteryOptimizations(getPackageName())) {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                openAppInfo(getPackageName());
            }
        } else {
            Toast.makeText(this, "Pil izni tamam", Toast.LENGTH_SHORT).show();
        }
    }

    private void openAutostartSettings() {
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName("com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"));
            startActivity(i);
            Toast.makeText(this, "Listede hem Dartex Aile Ekranı'nı hem Tailscale'i aç.", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            openAppInfo(getPackageName());
            Toast.makeText(this, "Bu telefonda ayrı otomatik başlatma ekranı yok; açılan sayfada pil/arka plan "
                    + "ayarlarına bak.", Toast.LENGTH_LONG).show();
        }
    }

    private void openAppInfo(String pkg) {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)));
            Toast.makeText(this, "Pil → \"Kısıtlama yok\" seç.", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Ayarlar açılamadı: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** Android'in kendi "Her zaman açık VPN" ayarı: sistem Tailscale'i kapatırsa kendisi geri açar. */
    private void showAlwaysOnVpnHelp() {
        new AlertDialog.Builder(this)
                .setTitle("Tailscale her zaman açık kalsın")
                .setMessage("Açılacak VPN ekranında:\n\n"
                        + "1) \"Tailscale\" satırının yanındaki DİŞLİ simgesine dokun.\n"
                        + "2) \"Her zaman açık VPN\" (Always-on VPN) seçeneğini AÇ.\n"
                        + "3) \"VPN olmadan bağlantıları engelle\" seçeneğini KAPALI bırak (açarsan Tailscale "
                        + "koptuğunda telefonun interneti de gider).\n\n"
                        + "Bunu hem bu telefonda hem diğer telefonlarda yap. Böylece Android Tailscale'i "
                        + "kapatsa bile kendisi yeniden açar. Ayrıca bu uygulama da Tailscale kapanınca "
                        + "en geç 1 dakika içinde yeniden açmayı dener.")
                .setPositiveButton("VPN ayarlarını aç", (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_VPN_SETTINGS));
                    } catch (Exception e) {
                        try {
                            startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
                        } catch (Exception ignored) {
                        }
                    }
                })
                .setNegativeButton("Kapat", null)
                .show();
    }

    /**
     * Family Link'li telefonda Tailscale'e Google ile giriş yapılamıyor ("beklenmedik hata").
     * Tailscale'in iki resmi yolu tarayıcı/Google girişi istemez: erişim kodu (auth key) ve
     * başka cihazdan QR ile onay. Erişim kodu QR'dan geldiyse panoya kopyalanır.
     */
    private void showTailscaleNoLoginHelp() {
        String key = Config.tsAuthKey(this);
        if (key.isEmpty()) key = pendingTsKey;
        boolean copied = false;
        if (!key.isEmpty()) {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("tailscale", key));
            copied = true;
        }
        String msg = "Bu telefonda hiçbir hesaba giriş yapılmaz, Family Link engel olmaz.\n\n"
                + "YOL 1 — Erişim kodu:\n"
                + (copied
                ? "• Erişim kodu panoya kopyalandı.\n"
                : "• Ebeveyn telefonunda: Dartex Aile Ekranı → \"QR kodu göster\" → \"Tailscale panelini aç\" → "
                + "\"Generate auth key\" → kodu kopyala ve bu telefona mesajla gönder, burada kopyala.\n")
                + "• Bu telefonda Tailscale'i aç. \"Sign in with Google\"a BASMA.\n"
                + "• Sağ üstteki ayarlar/profil simgesi → \"Accounts\" → sağ üstteki üç nokta (⋮) → "
                + "\"Use an auth key\" → kodu yapıştır → \"Add account\".\n\n"
                + "YOL 2 — Ebeveyn telefonundan onay:\n"
                + "• Bu telefonda Tailscale'de \"Log in\"e bas; bir QR kod ve altında bir kod çıkar.\n"
                + "• Ebeveyn telefonunda login.tailscale.com/admin/machines → \"Add device\" → \"Client device\" → "
                + "\"Android\" → \"Input code\" sekmesi → buradaki kodu yaz → \"Submit\".\n\n"
                + "Bağlanınca ekranın üstünde anahtar (VPN) simgesi görünür.";
        new AlertDialog.Builder(this)
                .setTitle("Tailscale'i Google girişi olmadan bağla")
                .setMessage(msg)
                .setPositiveButton("Tailscale'i aç", (d, w) -> TailscaleHelper.openOrInstall(this))
                .setNegativeButton("Kapat", null)
                .show();
    }

    private void showLastCrash() {
        String log = CrashHandler.readLast(this);
        if (log == null || log.trim().isEmpty()) {
            Toast.makeText(this, "Kayıtlı bir hata yok.", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Son hata")
                .setMessage(log)
                .setPositiveButton("Kopyala", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("hata", log));
                    Toast.makeText(this, "Kopyalandı, Claude'a yapıştırabilirsin.", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Kapat", null)
                .show();
    }
}
