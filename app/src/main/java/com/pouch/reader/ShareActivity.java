package com.pouch.reader;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.preference.PreferenceManager;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ShareActivity extends Activity {
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        if (Intent.ACTION_SEND.equals(getIntent().getAction())) {
            String text = getIntent().getStringExtra(Intent.EXTRA_TEXT);
            if (text != null) {
                Matcher m = Pattern.compile("https?://[^\\s<>]+", Pattern.CASE_INSENSITIVE).matcher(text);
                if (m.find()) {
                    String url = m.group().replaceAll("[.,;]+$", "");
                    android.content.SharedPreferences p = getSharedPreferences("pouch", MODE_PRIVATE);
                    String pending = p.getString("pending", "[]");
                    try {
                        org.json.JSONArray arr = new org.json.JSONArray(pending);
                        arr.put(url);
                        p.edit().putString("pending", arr.toString()).apply();
                    } catch (Exception ignored) { }
                }
            }
        }
        finish();
    }
}
