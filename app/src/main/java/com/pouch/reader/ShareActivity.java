package com.pouch.reader;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ShareActivity extends Activity {
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        boolean queued = false;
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
                        // commit() completes before the share confirmation is shown.
                        queued = p.edit().putString("pending", arr.toString()).commit();
                    } catch (Exception ignored) { }
                }
            }
        }
        Toast.makeText(getApplicationContext(), queued ? "Saved to Pouch - ready next time you open it" : "Pouch could not save this link", Toast.LENGTH_SHORT).show();
        finish();
    }
}
