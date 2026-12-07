package com.aile.ekran;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import org.json.JSONObject;

/**
 * Ebeveyn telefonunda: adres + anahtarı (ve istersen Tailscale erişim kodunu) bir QR koda çevirip gösterir.
 * Çocuğun telefonu bunu kamerayla okutunca elle yazmaya gerek kalmaz; erişim kodu da verilmişse
 * Tailscale'e hesaba girmeden otomatik katılım denenir.
 */
public class QrShowActivity extends Activity {
    private EditText tsKeyEt;
    private FrameLayout qrBox;
    private String addr, key;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(getResources().getColor(R.color.bg));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(getResources().getColor(R.color.primary));
        header.setPadding(dp(20), dp(22), dp(20), dp(22));
        TextView title = new TextView(this);
        title.setText("Eşleştirme Kodu");
        title.setTextSize(20);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        title.setTextColor(getResources().getColor(R.color.text_on_primary));
        header.addView(title);
        outer.addView(header);

        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));
        sv.addView(root);
        outer.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));

        addr = Config.usesLocalRelay(this) ? firstLocalAddress() : Config.server(this);
        key = Config.key(this);

        if (addr == null || addr.isEmpty() || key.isEmpty()) {
            LinearLayout warnCard = card();
            TextView status = new TextView(this);
            status.setText("Önce ana ekranda anahtarı yazıp Kaydet'e bas,\nTailscale'in bağlı olduğundan emin ol.");
            status.setGravity(Gravity.CENTER);
            warnCard.addView(status);
            root.addView(warnCard);
            setContentView(outer);
            return;
        }

        LinearLayout qrCard = card();
        qrBox = new FrameLayout(this);
        qrCard.addView(qrBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(320)));

        TextView caption = new TextView(this);
        caption.setText("Çocuğun telefonunda \"QR ile Kur\" düğmesiyle bu kodu okut.\n\n" + addr);
        caption.setTextColor(getResources().getColor(R.color.text_secondary));
        caption.setGravity(Gravity.CENTER);
        caption.setPadding(0, dp(12), 0, 0);
        qrCard.addView(caption);
        root.addView(qrCard);

        LinearLayout tsCard = card();
        TextView tsTitle = new TextView(this);
        tsTitle.setText("Hesapsız otomatik bağlantı (önerilir)");
        tsTitle.setTextColor(getResources().getColor(R.color.text_primary));
        tsTitle.setTextSize(16);
        tsTitle.setTypeface(tsTitle.getTypeface(), android.graphics.Typeface.BOLD);
        tsTitle.setPadding(0, 0, 0, dp(8));
        tsCard.addView(tsTitle);

        TextView tsLabel = new TextView(this);
        tsLabel.setText("Çocuğun telefonu Tailscale'e HİÇ GİRİŞ YAPMADAN otomatik katılsın: "
                + "aşağıdaki düğmeyle açılan sayfadan (login.tailscale.com) bir erişim kodu (authkey) üret, "
                + "kopyala, kutuya yapıştır. Bu kodu kimseyle paylaşma; bittiğinde panelden iptal edebilirsin.");
        tsLabel.setTextColor(getResources().getColor(R.color.text_secondary));
        tsLabel.setTextSize(13);
        tsCard.addView(tsLabel);

        tsCard.addView(btn("Tailscale panelini aç (kod üretmek için)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://login.tailscale.com/admin/settings/keys")));
            }
        }));

        tsKeyEt = new EditText(this);
        tsKeyEt.setSingleLine(true);
        tsKeyEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        tsKeyEt.setHint("tskey-auth-... (boş bırakılabilir)");
        tsKeyEt.setText(Config.tsAuthKey(this));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        elp.topMargin = dp(8);
        tsKeyEt.setLayoutParams(elp);
        tsCard.addView(tsKeyEt);

        tsCard.addView(btnPrimary("QR'ı güncelle", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Config.setTsAuthKey(QrShowActivity.this, tsKeyEt.getText().toString().trim());
                drawQr();
            }
        }));
        root.addView(tsCard);

        setContentView(outer);
        drawQr();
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

    private Button btnPrimary(String s, View.OnClickListener l) {
        Button b = btn(s, l);
        b.setBackgroundResource(R.drawable.bg_button_primary);
        b.setTextColor(getResources().getColor(R.color.text_on_primary));
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        return b;
    }

    private void drawQr() {
        qrBox.removeAllViews();
        String payload;
        try {
            JSONObject o = new JSONObject();
            o.put("addr", addr);
            o.put("key", key);
            String tsKey = tsKeyEt.getText().toString().trim();
            if (!tsKey.isEmpty()) o.put("tskey", tsKey);
            payload = o.toString();
        } catch (Exception e) {
            payload = "";
        }

        Bitmap qr = makeQr(payload, 900);
        if (qr != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(qr);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.CENTER;
            qrBox.addView(iv, lp);
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private Button btn(String s, View.OnClickListener l) {
        Button bt = new Button(this);
        bt.setText(s);
        bt.setAllCaps(false);
        bt.setBackgroundResource(R.drawable.bg_button_secondary);
        bt.setTextColor(getResources().getColor(R.color.primary));
        bt.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        bt.setLayoutParams(lp);
        bt.setOnClickListener(l);
        return bt;
    }

    private String firstLocalAddress() {
        try {
            for (java.net.NetworkInterface ni : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                for (java.net.InetAddress a : java.util.Collections.list(ni.getInetAddresses())) {
                    if (a instanceof java.net.Inet4Address && !a.isLoopbackAddress()) {
                        String h = a.getHostAddress();
                        if (h != null && h.startsWith("100.")) {
                            return "http://" + h + ":" + RelayService.PORT;
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private Bitmap makeQr(String text, int size) {
        try {
            BitMatrix m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size);
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565);
            for (int x = 0; x < size; x++) {
                for (int y = 0; y < size; y++) {
                    bmp.setPixel(x, y, m.get(x, y) ? Color.BLACK : Color.WHITE);
                }
            }
            return bmp;
        } catch (WriterException e) {
            return null;
        }
    }
}
