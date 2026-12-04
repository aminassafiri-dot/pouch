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
import java.util.zip.ZipOutputStream;
import java.util.zip.ZipEntry;
import android.net.Uri;
import android.widget.FrameLayout;
import android.view.View;
import android.view.WindowInsets;
import android.os.Build;

public class MainActivity extends Activity {
    private WebView ui, extractor;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private static final String UPDATE_URL = "https://aminassafiri-dot.github.io/pouch/index.html";
    private static final String HOME = "https://appassets.androidplatform.net/live/index.html";
    private boolean ready = false, capturing = false;
    private final ArrayDeque<String[]> captureQueue = new ArrayDeque<>();
    private Runnable captureTimeout;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        WebView.enableSlowWholeDocumentDraw();
        getWindow().setStatusBarColor(Color.rgb(248,250,252));
        getWindow().setNavigationBarColor(Color.rgb(248,250,252));
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.rgb(248,250,252));
        frame.setOnApplyWindowInsetsListener((v,insets)->{
            int top, bottom;
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars() | WindowInsets.Type.displayCutout());
                top=bars.top;bottom=bars.bottom;
            } else {top=insets.getSystemWindowInsetTop();bottom=insets.getSystemWindowInsetBottom();}
            v.setPadding(0,top,0,bottom);
            return insets;
        });
        ui = new WebView(this);
        frame.addView(ui,new FrameLayout.LayoutParams(-1,-1));
        setContentView(frame);
        frame.requestApplyInsets();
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
        String url = UPDATE_URL;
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
    private File diagnosticDir() {
        File f = new File(getFilesDir(), "diagnostic-captures");
        f.mkdirs();
        return f;
    }
    private String diagnosticKey(String url) {
        try {
            byte[] bytes = java.security.MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : bytes) b.append(String.format(java.util.Locale.ROOT, "%02x", x & 255));
            return b.toString();
        } catch (Exception e) { return Integer.toHexString(url.hashCode()); }
    }
    private void saveRawCapture(String url, String raw, String extracted, String custom) {
        new Thread(() -> {
            try {
                String key = diagnosticKey(url);
                String clipped = raw.length() > 4000000 ? raw.substring(0,4000000) : raw;
                try (FileOutputStream o = new FileOutputStream(new File(diagnosticDir(),key+".html"))) {
                    o.write(clipped.getBytes(StandardCharsets.UTF_8));
                }
                try (FileOutputStream o = new FileOutputStream(new File(diagnosticDir(),key+"-extracted.html"))) {
                    o.write(extracted.getBytes(StandardCharsets.UTF_8));
                }
                try (FileOutputStream o = new FileOutputStream(new File(diagnosticDir(),key+"-custom.html"))) {
                    o.write(custom.getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception ignored) {}
        }).start();
    }
    private void zipText(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
    // Render each saved article in a dedicated WebView and capture sequential PNG
    // segments. Work is serialized to avoid loading 10 pages into memory at once.
    private void exportDiagnosticsZip(String json) {
        handler.post(() -> {
            try {
                JSONObject payload = new JSONObject(json);
                JSONArray list = payload.getJSONArray("articles");
                File dir = new File(getCacheDir(), "pouch-export-" + System.currentTimeMillis());
                dir.mkdirs();
                captureDiagnosticArticle(payload, list, 0, dir);
            } catch (Exception e) {
                Toast.makeText(this, "Diagnostics failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }
    private void captureDiagnosticArticle(JSONObject payload, JSONArray list, int index, File dir) {
        if (index >= list.length()) {
            new Thread(() -> writeDiagnosticZip(payload, list, dir)).start();
            return;
        }
        try {
            JSONObject a = list.getJSONObject(index);
            String html = a.optString("html", "");
            if (html.isEmpty()) {
                captureDiagnosticArticle(payload, list, index + 1, dir);
                return;
            }
            WebView render = new WebView(this);
            render.getSettings().setJavaScriptEnabled(false);
            render.getSettings().setBlockNetworkLoads(false);
            render.getSettings().setLoadsImagesAutomatically(true);
            // Keep this renderer attached and laid out but outside the visible screen.
            FrameLayout parent = (FrameLayout) ui.getParent();
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Math.max(320, ui.getWidth()), Math.max(640, ui.getHeight()));
            render.setTranslationX(10000f);
            parent.addView(render, lp);
            final boolean[] finished = {false};
            Runnable complete = () -> {
                if (finished[0]) return;
                finished[0] = true;
                try { saveScreenshotSegments(render, dir, index); }
                catch (Exception | OutOfMemoryError e) {
                    try (FileOutputStream out = new FileOutputStream(new File(dir, "article-" + index + "-error.txt"))) {
                        out.write(String.valueOf(e).getBytes(StandardCharsets.UTF_8));
                    } catch (Exception ignored) {}
                }
                parent.removeView(render);
                render.destroy();
                captureDiagnosticArticle(payload, list, index + 1, dir);
            };
            render.setWebViewClient(new WebViewClient() {
                @Override public void onPageFinished(WebView v, String url) {
                    handler.postDelayed(complete, 1500);
                }
            });
            handler.postDelayed(complete, 12000);
            String document = "<!doctype html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><style>body{font-family:Georgia,serif;font-size:17px;line-height:1.6;margin:18px;color:#192839;background:white}img{max-width:100%;height:auto}figure{margin:1em 0}table{max-width:100%;display:block;overflow:auto}h1,h2,h3{line-height:1.3}</style></head><body><h1>" + android.text.TextUtils.htmlEncode(a.optString("title")) + "</h1>" + html + "</body></html>";
            render.loadDataWithBaseURL("https://appassets.androidplatform.net/", document, "text/html", "UTF-8", null);
        } catch (Exception e) {
            captureDiagnosticArticle(payload, list, index + 1, dir);
        }
    }
    private void saveScreenshotSegments(WebView render, File dir, int index) throws IOException {
        Picture pic = render.capturePicture();
        if (pic == null || pic.getWidth() <= 0 || pic.getHeight() <= 0)
            throw new IOException("WebView returned empty picture");
        int width = Math.min(1080, Math.max(320, render.getWidth()));
        float scale = (float) width / pic.getWidth();
        int fullHeight = (int) Math.ceil(pic.getHeight() * scale);
        if (fullHeight <= 0) throw new IOException("Empty rendered article");
        if (fullHeight > 80000) throw new IOException("Article exceeds 80000px safety limit");
        int segmentHeight = 2500;
        for (int y = 0, part = 1; y < fullHeight; y += segmentHeight, part++) {
            int h = Math.min(segmentHeight, fullHeight - y);
            Bitmap bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888);
            try {
                Canvas canvas = new Canvas(bmp);
                canvas.drawColor(Color.WHITE);
                canvas.translate(0, -y);
                canvas.scale(scale, scale);
                pic.draw(canvas);
                File out = new File(dir, "article-" + index + "-part-" + String.format(java.util.Locale.ROOT, "%03d", part) + ".png");
                try (FileOutputStream stream = new FileOutputStream(out)) {
                    if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, stream)) throw new IOException("PNG encode failed");
                }
            } finally { bmp.recycle(); }
        }
    }
    private void writeDiagnosticZip(JSONObject payload, JSONArray list, File dir) {
        Uri uri = null;
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, "Pouch-Diagnostics-" + System.currentTimeMillis() + ".zip");
            values.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
            values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            values.put(MediaStore.Downloads.IS_PENDING, 1);
            uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IOException("Cannot create ZIP");
            try (OutputStream output = getContentResolver().openOutputStream(uri);
                 ZipOutputStream zip = new ZipOutputStream(output)) {
                zipText(zip, "manifest.json", payload.toString(2));
                for (int i = 0; i < list.length(); i++) {
                    JSONObject a = list.getJSONObject(i);
                    String url = a.optString("url");
                    String prefix = String.format(java.util.Locale.ROOT, "article-%02d/", i + 1);
                    zipText(zip, prefix + "url.txt", url);
                    zipText(zip, prefix + "cleaned.html", a.optString("html"));
                    zipText(zip, prefix + "extracted-text.txt", a.optString("text"));
                    zipText(zip, prefix + "diagnostics.json", a.optJSONObject("diagnostics") != null ? a.getJSONObject("diagnostics").toString(2) : "{}");
                    String key = diagnosticKey(url);
                    for (String suffix : new String[]{".html", "-extracted.html", "-custom.html"}) {
                        File f = new File(diagnosticDir(), key + suffix);
                        if (!f.exists()) continue;
                        String name = suffix.equals(".html") ? "original.html" : suffix.equals("-extracted.html") ? "readability.html" : "custom-extraction.html";
                        addZipFile(zip, prefix + name, f);
                    }
                    final int articleIndex = i;
                    File[] captures = dir.listFiles((d, name) -> name.startsWith("article-" + articleIndex + "-"));
                    if (captures != null) {
                        java.util.Arrays.sort(captures, java.util.Comparator.comparing(File::getName));
                        for (File f : captures) addZipFile(zip, prefix + f.getName().substring(("article-" + i + "-").length()), f);
                    }
                }
            }
            values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0);
            getContentResolver().update(uri, values, null, null);
            handler.post(() -> Toast.makeText(this, "Diagnostics ZIP saved to Downloads", Toast.LENGTH_LONG).show());
        } catch (Exception e) {
            if (uri != null) getContentResolver().delete(uri, null, null);
            handler.post(() -> Toast.makeText(this, "Diagnostic export failed: " + e.getMessage(), Toast.LENGTH_LONG).show());
        } finally {
            File[] files = dir.listFiles(); if (files != null) for (File f : files) f.delete(); dir.delete();
        }
    }
    private void addZipFile(ZipOutputStream zip, String name, File f) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) != -1) zip.write(buf, 0, n);
        }
        zip.closeEntry();
    }
    public class Bridge {
        @JavascriptInterface public void saveRawCapture(String url,String raw,String extracted,String custom){MainActivity.this.saveRawCapture(url,raw,extracted,custom);}
        @JavascriptInterface public void exportDiagnosticsZip(String json){MainActivity.this.exportDiagnosticsZip(json);}
        @JavascriptInterface public void exportArticlePng() { handler.post(() -> MainActivity.this.exportArticlePng()); }
        @JavascriptInterface public void captureWithScript(String url, String script) {
            handler.post(() -> {
                try {
                    URL u = new URL(url);
                    if (!("https".equals(u.getProtocol()) || "http".equals(u.getProtocol()))) return;
                    if (script == null || script.length() > 600000) return;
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
            // Update URL is fixed in the Android shell.
            checkUpdate();
        }
        @JavascriptInterface public String getUpdateUrl() { return UPDATE_URL; }
    }
    @Override public void onBackPressed() { js("window.goBack && window.goBack()"); }
    @Override protected void onDestroy() {
        if (captureTimeout != null) handler.removeCallbacks(captureTimeout);
        if (extractor != null) extractor.destroy();
        if (ui != null) ui.destroy();
        super.onDestroy();
    }
}
