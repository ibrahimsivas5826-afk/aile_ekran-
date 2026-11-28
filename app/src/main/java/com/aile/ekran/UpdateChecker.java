package com.aile.ekran;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * dartextools.com uzerinden surum/erisim kontrolu.
 *
 * dartextools.com'a konulacak her program icin ortak kural: siteye konulmadan once guncelleme
 * uyarisi ve lisans/erisim kontrolu yuklu olsun. Bu sinif o kuralin bu uygulamadaki (Dartex Aile Ekrani)
 * karsiligi: dartextools.com'da asagidaki JSON dosyasi yayinlandiginda calismaya baslar, siteye
 * henuz konulmadiysa (dosya yoksa / internet yoksa) sessizce atlanir ve uygulama normal calismaya
 * devam eder - yani site hazir olmadan uygulamayi hicbir sekilde kitlemez.
 *
 * dartextools.com'da beklenen dosya: https://dartextools.com/surumler/aile-ekran.json
 * Ornek icerik:
 *   {
 *     "versionCode": 10,
 *     "versionName": "1.9",
 *     "apkUrl": "https://dartextools.com/indir/aile-ekran.apk",
 *     "aktif": true,
 *     "mesaj": "Bu uygulama su an kullanima kapali."
 *   }
 * - versionCode telefondakinden buyukse: guncelleme penceresi gosterilir (indirme linki apkUrl).
 * - aktif=false ise: mesaj gosterilir ve uygulama kapatilir (uzaktan erisim kontrolu).
 * - versionName/mesaj/apkUrl alanlari olmasa da calisir (hepsi opsiyonel).
 */
final class UpdateChecker {
    // Her program icin ayri bir slug/dosya kullanilacak: dartextools.com/surumler/<slug>.json
    private static final String MANIFEST_URL = "https://dartextools.com/surumler/aile-ekran.json";

    private UpdateChecker() {
    }

    static void check(final Activity act) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final JSONObject json = fetch(MANIFEST_URL);
                    if (json == null) return;

                    final int remoteCode = json.optInt("versionCode", -1);
                    final boolean aktif = json.optBoolean("aktif", true);
                    final String mesaj = json.optString("mesaj", "Bu uygulama su an kullanilamiyor.");
                    final String apkUrl = json.optString("apkUrl", "");
                    final String versionName = json.optString("versionName", "");

                    int localCode;
                    try {
                        PackageInfo pi = act.getPackageManager().getPackageInfo(act.getPackageName(), 0);
                        localCode = pi.versionCode;
                    } catch (Exception e) {
                        localCode = -1;
                    }
                    final int finalLocalCode = localCode;

                    act.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (act.isFinishing()) return;
                            if (!aktif) {
                                showBlocked(act, mesaj);
                            } else if (remoteCode > 0 && finalLocalCode > 0 && remoteCode > finalLocalCode) {
                                showUpdate(act, versionName, apkUrl);
                            }
                        }
                    });
                } catch (Exception ignored) {
                    // Site henuz yayinlanmadi, internet yok, veya dosya bozuk: uygulamayi hicbir
                    // sekilde etkileme, sessizce devam et.
                }
            }
        }).start();
    }

    private static JSONObject fetch(String urlStr) throws Exception {
        HttpURLConnection c = null;
        try {
            URL url = new URL(urlStr);
            c = (HttpURLConnection) url.openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(6000);
            c.setRequestMethod("GET");
            int code = c.getResponseCode();
            if (code != 200) return null;
            InputStream in = c.getInputStream();
            StringBuilder sb = new StringBuilder();
            BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            return new JSONObject(sb.toString());
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static void showUpdate(Activity act, String versionName, final String apkUrl) {
        String msg = versionName.isEmpty()
                ? "Yeni bir surum yayinlandi."
                : "Yeni surum hazir: " + versionName;
        AlertDialog.Builder b = new AlertDialog.Builder(act)
                .setTitle("Guncelleme var")
                .setMessage(msg)
                .setCancelable(true)
                .setNegativeButton("Daha sonra", null);
        if (!apkUrl.isEmpty()) {
            b.setPositiveButton("Indir", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int which) {
                    try {
                        act.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(apkUrl)));
                    } catch (Exception ignored) {
                    }
                }
            });
        }
        b.show();
    }

    private static void showBlocked(final Activity act, String mesaj) {
        new AlertDialog.Builder(act)
                .setTitle("Erisim kapali")
                .setMessage(mesaj)
                .setCancelable(false)
                .setPositiveButton("Tamam", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        act.finishAffinity();
                    }
                })
                .show();
    }
}
