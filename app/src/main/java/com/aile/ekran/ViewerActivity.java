package com.aile.ekran;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.net.HttpURLConnection;
import java.util.ArrayList;

/**
 * Ebeveyn telefonu: çocuk telefonlarının ekranını canlı gösterir.
 * Tek telefon (EXTRA_DEVICE) ya da birden fazla telefon yan yana (EXTRA_DEVICES).
 * Çoklu görünümde bir ekrana dokununca o telefon tam ekran açılır.
 */
public class ViewerActivity extends Activity {
    static final String EXTRA_DEVICE = "device";
    static final String EXTRA_DEVICES = "devices";

    private final ArrayList<Cell> cells = new ArrayList<Cell>();

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    /** Bir telefonun ekranı: kendi görüntüsü, adı, durum yazısı ve kendi bağlantı döngüsü. */
    private class Cell {
        final String device; // sunucuya gönderilen ad ("" ise sunucu en son bağlananı seçer)
        final String label;  // ekranda görünen ad
        final ImageView iv;
        final TextView status;
        final Button askBtn;
        volatile long askedAt = 0;
        volatile boolean running = false;
        Thread worker;

        Cell(String device, String label, FrameLayout box, boolean showName) {
            this.device = device;
            this.label = label;
            iv = new ImageView(ViewerActivity.this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            box.addView(iv, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

            if (showName) {
                TextView name = new TextView(ViewerActivity.this);
                name.setText(label);
                name.setTextColor(Color.WHITE);
                name.setTextSize(13);
                name.setBackgroundColor(0xAA1E4FBE);
                name.setPadding(dp(8), dp(4), dp(8), dp(4));
                FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
                nlp.gravity = Gravity.TOP | Gravity.START;
                box.addView(name, nlp);
            }

            status = new TextView(ViewerActivity.this);
            status.setTextColor(Color.WHITE);
            status.setTextSize(13);
            status.setGravity(Gravity.CENTER);
            status.setBackgroundColor(0xAA000000);
            status.setPadding(dp(10), dp(8), dp(10), dp(8));
            status.setText(label + " bekleniyor…");
            FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            slp.gravity = Gravity.CENTER;
            box.addView(status, slp);

            // Paylaşım kapalıyken görünür: basınca çocuğun ekranında büyük "Ekran paylaş" çıkar.
            askBtn = new Button(ViewerActivity.this);
            askBtn.setText("Bunu aç");
            askBtn.setAllCaps(false);
            askBtn.setTextSize(showName ? 15 : 20);
            askBtn.setTextColor(Color.WHITE);
            askBtn.setBackgroundColor(0xFF1E8E3E);
            askBtn.setPadding(dp(28), dp(12), dp(28), dp(12));
            askBtn.setVisibility(View.GONE);
            askBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    askShare();
                }
            });
            FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            alp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            alp.bottomMargin = dp(28);
            box.addView(askBtn, alp);
        }

        /** Çocuk telefonuna "ekran paylaşımı iste" komutunu gönderir. */
        void askShare() {
            askedAt = System.currentTimeMillis();
            askBtn.setEnabled(false);
            new Thread(new Runnable() {
                @Override
                public void run() {
                    String q = "";
                    try {
                        if (!device.isEmpty()) q = "?device=" + java.net.URLEncoder.encode(device, "UTF-8");
                        Net.get(ViewerActivity.this, "/ask" + q, 8000);
                        toast("İstek gönderildi. Çocuğun ekranında büyük \"Ekran paylaş\" düğmesi çıkacak.");
                    } catch (Exception e) {
                        askedAt = 0;
                        toast("İstek gönderilemedi. Bağlantıyı kontrol et.");
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            askBtn.setEnabled(true);
                        }
                    });
                }
            }).start();
        }

        void toast(final String s) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(ViewerActivity.this, s, Toast.LENGTH_LONG).show();
                }
            });
        }

        void showAsk(final boolean on) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    askBtn.setVisibility(on ? View.VISIBLE : View.GONE);
                }
            });
        }

        boolean askedRecently() {
            return askedAt > 0 && System.currentTimeMillis() - askedAt < 10 * 60 * 1000L;
        }

        void setStatus(final String s) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    status.setText(s);
                    status.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
                }
            });
        }

        void start() {
            running = true;
            worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    loop();
                }
            }, "viewer-" + device);
            worker.start();
        }

        void stop() {
            running = false;
            if (worker != null) worker.interrupt();
        }

        private void pause(long ms) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException ignored) {
            }
        }

        private void loop() {
            long since = 0;
            String q = "";
            if (!device.isEmpty()) {
                try {
                    q = "&device=" + java.net.URLEncoder.encode(device, "UTF-8");
                } catch (Exception ignored) {
                }
            }
            while (running) {
                HttpURLConnection c = null;
                try {
                    c = Net.open(ViewerActivity.this, "/frame?since=" + since + q, "GET", 12000);
                    int code = c.getResponseCode();
                    boolean childOn = "1".equals(c.getHeaderField("X-Child"));
                    boolean sharing = "1".equals(c.getHeaderField("X-Sharing"));
                    if (code == 200) {
                        since = Long.parseLong(c.getHeaderField("X-Seq"));
                        double age = 0;
                        try {
                            age = Double.parseDouble(c.getHeaderField("X-Age"));
                        } catch (Exception ignored) {
                        }
                        byte[] data = Net.readAll(c.getInputStream());
                        final Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length);
                        final String st;
                        if (!childOn) {
                            st = "Bağlı değil — son görüntü (" + (int) age + " sn önce)";
                        } else if (!sharing) {
                            st = askedRecently()
                                    ? "İstek gönderildi — çocuğun ekranında \"Ekran paylaş\" bekliyor"
                                    : "Ekran paylaşımı kapalı — son görüntü";
                        } else if (age > 5) {
                            st = (int) age + " sn önceki görüntü";
                        } else {
                            st = "";
                        }
                        showAsk(childOn && !sharing);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (bm != null) iv.setImageBitmap(bm);
                                status.setText(st);
                                status.setVisibility(st.isEmpty() ? View.GONE : View.VISIBLE);
                            }
                        });
                    } else if (code == 204) {
                        showAsk(childOn && !sharing);
                        if (!childOn) {
                            setStatus(label + "\nbağlı değil");
                        } else if (!sharing) {
                            setStatus(askedRecently()
                                    ? label + "\nistek gönderildi.\nÇocuğun ekranında büyük \"Ekran paylaş\"\ndüğmesi çıktı, basmasını bekliyorum."
                                    : label + "\nbağlı ama ekran paylaşımı kapalı.\nAşağıdaki \"Bunu aç\"a bas:\nçocuğun ekranında \"Ekran paylaş\" çıksın.");
                        } else {
                            setStatus(label + "\ngörüntü bekleniyor…");
                        }
                    } else if (code == 401) {
                        setStatus("Anahtar yanlış");
                        pause(3000);
                    } else {
                        setStatus("Sunucu hatası: " + code);
                        pause(3000);
                    }
                } catch (Exception e) {
                    if (!running) break;
                    setStatus("Sunucuya bağlanılamıyor…");
                    pause(2500);
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        ArrayList<String> list = new ArrayList<String>();
        String[] many = getIntent().getStringArrayExtra(EXTRA_DEVICES);
        if (many != null) {
            for (String s : many) if (s != null && !s.trim().isEmpty()) list.add(s);
        }
        String one = getIntent().getStringExtra(EXTRA_DEVICE);
        if (list.isEmpty() && one != null && !one.trim().isEmpty()) list.add(one);
        if (list.isEmpty()) list.add(""); // eski tek-telefon kullanımı: sunucu en son bağlananı seçer

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        int n = list.size();
        // Telefon ekranları uzun olduğu için: 2-3 telefon tek satırda yan yana, daha fazlası 2 sütun.
        int cols = n <= 3 ? n : 2;
        int rows = (n + cols - 1) / cols;
        boolean multi = n > 1;

        int idx = 0;
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            root.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            for (int c = 0; c < cols; c++) {
                FrameLayout box = new FrameLayout(this);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                if (multi) lp.setMargins(dp(1), dp(1), dp(1), dp(1));
                row.addView(box, lp);
                if (idx < n) {
                    final String dev = list.get(idx);
                    String label = dev.isEmpty() ? "Çocuğun telefonu" : dev;
                    cells.add(new Cell(dev, label, box, multi));
                    if (multi) {
                        box.setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                Intent i = new Intent(ViewerActivity.this, ViewerActivity.class);
                                i.putExtra(EXTRA_DEVICE, dev);
                                startActivity(i);
                            }
                        });
                    }
                }
                idx++;
            }
        }
        setContentView(root);
    }

    @Override
    protected void onStart() {
        super.onStart();
        for (Cell c : cells) c.start();
    }

    @Override
    protected void onStop() {
        for (Cell c : cells) c.stop();
        super.onStop();
    }
}
