package com.aile.ekran;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** Ebeveyn telefonu: birden fazla çocuk telefonunu listeler, hangisi bağlı hangisi değil gösterir.
 * Bir satıra dokununca o telefonun ekranını açar. */
public class DevicesActivity extends Activity {
    private LinearLayout list;
    private TextView status;
    private final Handler poll = new Handler(Looper.getMainLooper());
    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            refresh();
            poll.postDelayed(this, 4000);
        }
    };

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setBackgroundResource(R.drawable.bg_card);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        c.setLayoutParams(lp);
        return c;
    }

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
        title.setText("Cihazlar");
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

        status = new TextView(this);
        status.setTextColor(getResources().getColor(R.color.text_secondary));
        status.setPadding(0, 0, 0, dp(12));
        root.addView(status);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);

        setContentView(outer);
    }

    @Override
    protected void onResume() {
        super.onResume();
        poll.removeCallbacks(pollRunnable);
        poll.post(pollRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        poll.removeCallbacks(pollRunnable);
    }

    private void refresh() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String body = Net.get(DevicesActivity.this, "/status", 8000);
                    final JSONArray arr = new JSONObject(body).optJSONArray("devices");
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            render(arr);
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            status.setText("Sunucuya bağlanılamadı: " + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private void render(JSONArray arr) {
        list.removeAllViews();
        if (arr == null || arr.length() == 0) {
            status.setText("Henüz hiçbir çocuk telefonu bağlanmadı.\nÇocuğun telefonunda \"QR ile Kur\" ile eşleştirmeyi tamamla.");
            return;
        }
        int online = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject d = arr.optJSONObject(i);
            if (d != null && d.optBoolean("online")) online++;
        }
        status.setText(arr.length() + " telefon kayıtlı, " + online + " tanesi şu an bağlı.");

        for (int i = 0; i < arr.length(); i++) {
            final JSONObject d = arr.optJSONObject(i);
            if (d == null) continue;
            final String name = d.optString("name", "Bilinmeyen telefon");
            boolean isOnline = d.optBoolean("online");
            String lastUnlock = d.optString("last_unlock", "");

            LinearLayout row = card();

            View dot = new View(this);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(14), dp(14));
            dlp.rightMargin = dp(14);
            dot.setLayoutParams(dlp);
            dot.setBackgroundResource(isOnline ? R.drawable.dot_green : R.drawable.dot_gray);
            row.addView(dot);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView nameTv = new TextView(this);
            nameTv.setText(name);
            nameTv.setTextColor(getResources().getColor(R.color.text_primary));
            nameTv.setTextSize(16);
            nameTv.setTypeface(nameTv.getTypeface(), android.graphics.Typeface.BOLD);
            col.addView(nameTv);
            TextView subTv = new TextView(this);
            subTv.setText(isOnline
                    ? "Bağlı" + (lastUnlock.isEmpty() ? "" : " · son açılış: " + lastUnlock)
                    : "Bağlı değil" + (lastUnlock.isEmpty() ? "" : " · son açılış: " + lastUnlock));
            subTv.setTextColor(getResources().getColor(R.color.text_secondary));
            subTv.setTextSize(13);
            col.addView(subTv);
            row.addView(col);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Intent i = new Intent(DevicesActivity.this, ViewerActivity.class);
                    i.putExtra(ViewerActivity.EXTRA_DEVICE, name);
                    startActivity(i);
                }
            });

            list.addView(row);
        }
    }
}
