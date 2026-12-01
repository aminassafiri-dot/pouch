package com.pouch.reader;

import android.app.Activity;
import android.os.Bundle;
import android.webkit.*;
import android.content.*;
import android.os.Handler;
import android.os.Looper;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Picture;
import android.provider.MediaStore;
import android.content.ContentValues;
import android.os.Environment;
import android.widget.Toast;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewClientCompat;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;

public class MainActivity extends Activity {
    private WebView ui, extractor;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private static final String HOME = "https://appassets.androidplatform.net/live/index.html";
    private boolean ready = false, capturing = false;
    private final ArrayDeque<String[]> captureQueue = new ArrayDeque<>();
    private Runnable captureTimeout;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        WebView.enableSlowWholeDocumentDraw();
        ui = new WebView(this);
        setContentView(ui);
        ui.getSettings().setJavaScriptEnabled(true);
        ui.getSettings().setDomStorageEnabled(true);
        ui.getSettings().setAllowFileAccess(false);
        ui.getSettings().setAllowContentAccess(false);
        ui.addJavascriptInterface(new Bridge(), "PouchNative");
        WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
            .addPathHandler("/live/", path -> {
                if (!"index.html".equals(path)) return null;
                try {
                    File f = new File(getFilesDir(), "index.html");
                    InputStream in = f.exists() ? new FileInputStream(f) : getAssets().open("index.html");
                    return new WebResourceResponse("text/html", "UTF-8", in);
                } catch (IOException e) { return null; }
            }).build();
        ui.setWebViewClient(new WebViewClientCompat() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return loader.shouldInterceptRequest(r.getUrl());
            }
            @Override public void onPageFinished(WebView v, String url) {
                if (HOME.equals(url)) { ready = true; deliverPending(); }
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if (!HOME.equals(r.getUrl().toString())) {
                    Intent intent = new Intent(Intent.ACTION_VIEW, r.getUrl());
                    try { startActivity(intent); } catch (Exception ignored) {}
                    return true;
                }
                return false;
            }
        });
        ui.loadUrl(HOME);
        checkUpdate();
    }
    @Override protected void onResume() { super.onResume(); if (ready) deliverPending(); }
    private void js(String code) { handler.post(() -> { if (ui != null) ui.evaluateJavascript(code, null); }); }
    private void deliverPending() {
        android.content.SharedPreferences p = getSharedPreferences("pouch", MODE_PRIVATE);
        String pending = p.getString("pending", "[]");
        p.edit().remove("pending").apply();
        js("window.receiveSharedUrls(" + pending + ")");
    }
    private void checkUpdate() {
        String url = getSharedPreferences("pouch", MODE_PRIVATE).getString("updateUrl", "");
        if (url.isEmpty()) return;
        new Thread(() -> {
            try {
                URL u = new URL(url);
                if (!"https".equalsIgnoreCase(u.getProtocol()) || !u.getHost().endsWith(".github.io")) return;
                HttpURLConnection c = (HttpURLConnection) u.openConnection();
                c.setConnectTimeout(8000); c.setReadTimeout(8000); c.setInstanceFollowRedirects(false);
                if (c.getResponseCode() != 200) { c.disconnect(); return; }
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[8192]; int n;
                    while ((n = in.read(buf)) != -1) { bytes.write(buf, 0, n); if (bytes.size() > 1000000) return; }
                }
                c.disconnect();
                byte[] data = bytes.toByteArray();
                String html = new String(data, StandardCharsets.UTF_8);
                if (!html.contains("POUCH_APP_V1")) return;
                File f = new File(getFilesDir(), "index.html");
                if (f.exists()) {
                    try (InputStream in = new FileInputStream(f)) {
                        if (java.util.Arrays.equals(data, readAll(in))) return;
                    }
                }
                File temp = new File(getFilesDir(), "index.tmp");
                try (FileOutputStream out = new FileOutputStream(temp)) { out.write(data); }
                if (!temp.renameTo(f)) return;
                handler.post(() -> { ready = false; ui.loadUrl(HOME); });
            } catch (Exception ignored) { }
        }).start();
    }
    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] a = new byte[8192]; int n;
        while ((n = in.read(a)) != -1) b.write(a, 0, n);
        return b.toByteArray();
    }
    private void nextCapture() {
        if (captureTimeout != null) handler.removeCallbacks(captureTimeout);
        String[] job = captureQueue.poll();
        if (job == null) { capturing = false; if (extractor != null) { extractor.destroy(); extractor = null; } return; }
        capturing = true;
        if (extractor != null) { extractor.destroy(); extractor = null; }
        WebView view = new WebView(this);
        extractor = view;
        view.getSettings().setJavaScriptEnabled(true);
        view.getSettings().setDomStorageEnabled(true);
        view.getSettings().setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        view.getSettings().setAllowFileAccess(false);
        view.getSettings().setAllowContentAccess(false);
        final boolean[] done = {false};
        captureTimeout = () -> {
            if (extractor != view || done[0]) return;
            done[0] = true;
            js("window.captureFailed(" + JSONObject.quote(job[0]) + ")");
            nextCapture();
        };
        handler.postDelayed(captureTimeout, 25000);
        view.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String page) {
                handler.postDelayed(() -> {
                    if (extractor != v || done[0]) return;
                    done[0] = true;
                    v.evaluateJavascript(job[1], result -> {
                        try {
                            String decoded = new JSONArray("[" + result + "]").getString(0);
                            js("window.captureComplete(" + JSONObject.quote(job[0]) + "," + JSONObject.quote(decoded) + ")");
                        } catch (Exception e) { js("window.captureFailed(" + JSONObject.quote(job[0]) + ")"); }
                        nextCapture();
                    });
                }, 1800);
            }
            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame() && !done[0]) { done[0] = true; js("window.captureFailed(" + JSONObject.quote(job[0]) + ")"); nextCapture(); }
            }
        });
        view.loadUrl(job[0]);
    }
    private void exportArticlePng() {
        Toast.makeText(this, "Preparing article PNG...", Toast.LENGTH_SHORT).show();
        handler.postDelayed(() -> {
            try {
                Picture pic = ui.capturePicture();
                if (pic == null || pic.getWidth() <= 0 || pic.getHeight() <= 0) throw new IOException("Empty page");
                int width = Math.min(1600, Math.max(1, ui.getWidth()));
                float scale = (float) width / pic.getWidth();
                int height = (int) Math.ceil(pic.getHeight() * scale);
                if (height <= 0 || height > 16000 || (long)width * height > 16000000L)
                    throw new IOException("Article too long for a single PNG");
                Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                try {
                    Canvas canvas = new Canvas(bitmap);
                    canvas.drawColor(Color.WHITE);
                    canvas.scale(scale, scale);
                    pic.draw(canvas);
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Images.Media.DISPLAY_NAME, "Pouch-article-" + System.currentTimeMillis() + ".png");
                    values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                    values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Pouch");
                    values.put(MediaStore.Images.Media.IS_PENDING, 1);
                    android.net.Uri target = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                    if (target == null) throw new IOException("Cannot create file");
                    boolean success = false;
                    try (OutputStream out = getContentResolver().openOutputStream(target)) {
                        if (out == null) throw new IOException("Cannot open file");
                        success = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                    } finally { if (!success) getContentResolver().delete(target, null, null); }
                    if (!success) throw new IOException("PNG encoding failed");
                    values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0);
                    getContentResolver().update(target, values, null, null);
                    Toast.makeText(this, "Saved to Pictures/Pouch", Toast.LENGTH_LONG).show();
                } finally { bitmap.recycle(); }
            } catch (Exception | OutOfMemoryError e) {
                Toast.makeText(this, "PNG export failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }, 400);
    }
    public class Bridge {
        @JavascriptInterface public void exportArticlePng() { handler.post(() -> MainActivity.this.exportArticlePng()); }
        @JavascriptInterface public void captureWithScript(String url, String script) {
            handler.post(() -> {
                try {
                    URL u = new URL(url);
                    if (!("https".equals(u.getProtocol()) || "http".equals(u.getProtocol()))) return;
                    if (script == null || script.length() > 100000) return;
                    captureQueue.add(new String[]{url, script});
                    if (!capturing) nextCapture();
                } catch (Exception ignored) { }
            });
        }
        @JavascriptInterface public void setUpdateUrl(String url) {
            if (!url.isEmpty()) {
                try {
                    URL u = new URL(url);
                    if (!"https".equals(u.getProtocol()) || !u.getHost().endsWith(".github.io") || !u.getPath().endsWith("/index.html")) return;
                } catch (Exception e) { return; }
            }
            getSharedPreferences("pouch", MODE_PRIVATE).edit().putString("updateUrl", url).apply();
            checkUpdate();
        }
        @JavascriptInterface public String getUpdateUrl() { return getSharedPreferences("pouch", MODE_PRIVATE).getString("updateUrl", ""); }
    }
    @Override public void onBackPressed() { js("window.goBack && window.goBack()"); }
    @Override protected void onDestroy() {
        if (captureTimeout != null) handler.removeCallbacks(captureTimeout);
        if (extractor != null) extractor.destroy();
        if (ui != null) ui.destroy();
        super.onDestroy();
    }
}
