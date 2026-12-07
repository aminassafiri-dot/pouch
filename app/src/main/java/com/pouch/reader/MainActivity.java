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
import android.graphics.BitmapFactory;
import android.graphics.Paint;
import android.graphics.RectF;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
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
    // Offline image store is shared by every Activity instance so downloads survive recreation.
    private static OfflineStore STORE;
    private OfflineStore offline;
    private OfflineStore.JsSink offlineSink;
    private static final int REQ_PICK_BACKUP = 7101;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        synchronized (MainActivity.class) {
            if (STORE == null) STORE = new OfflineStore(new File(getFilesDir(), "offline"));
            offline = STORE;
        }
        offlineSink = code -> js(code);
        offline.setSink(offlineSink);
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
              })
              .addPathHandler("/offline/", path -> offline.serve(path))
              .build();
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
    /**
     * Offline image storage for Pouch.
     *
     * Layout:  files/offline/<articleKey>/<hash>.<ext>   full-size images
     *          files/offline/<articleKey>/map.json       original URL -> local file name
     *          files/offline/<articleKey>/thumb.jpg      small list thumbnail (kept after archiving)
     *
     * Concurrency model: one background queue; for each article the most recent request
     * (download / archive / delete) wins. Older queued or running work for that article
     * notices it is stale, stops quietly and never reports back.
     */
    static final class OfflineStore {
        interface JsSink { void run(String js); }

        private static final String UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";
        private static final int MAX_IMAGE_BYTES = 8 * 1024 * 1024;
        private static final long MAX_ARTICLE_BYTES = 50L * 1024 * 1024;
        private static final int MAX_IMAGES = 80;
        private static final int THUMB_W = 160, THUMB_H = 128;
        private static final String THUMB = "thumb.jpg", MAP = "map.json";
        private static final long ORPHAN_MIN_AGE_MS = 10L * 60 * 1000;
        private static final java.util.regex.Pattern KEY_RE = java.util.regex.Pattern.compile("[0-9a-f]{24}");
        private static final java.util.regex.Pattern NAME_RE = java.util.regex.Pattern.compile("[A-Za-z0-9._-]{1,64}");

        private final File root;
        private volatile JsSink sink;
        private final ConcurrentHashMap<String, Integer> epochs = new ConcurrentHashMap<>();
        private final AtomicInteger generation = new AtomicInteger();
        private final ExecutorService queue = Executors.newSingleThreadExecutor(daemon("pouch-images"));

        OfflineStore(File root) {
            this.root = root;
            root.mkdirs();
        }

        private static java.util.concurrent.ThreadFactory daemon(final String name) {
            return r -> {
                Thread t = new Thread(r, name);
                t.setDaemon(true);
                t.setPriority(Thread.MIN_PRIORITY);
                return t;
            };
        }

        void setSink(JsSink s) { sink = s; }

        /** Detach only if the given sink is still the active one (Activity recreation safe). */
        void clearSink(JsSink s) { if (sink == s) sink = null; }

        private void js(String code) {
            JsSink s = sink;
            if (s != null) s.run(code);
        }

        private static String q(String s) { return JSONObject.quote(s == null ? "" : s); }

        // ---------------------------------------------------------------- identity

        static String key(String url) { return hash("SHA-256", url).substring(0, 24); }

        private static String fileStem(String url) { return hash("SHA-1", url).substring(0, 16); }

        private static String hash(String algo, String s) {
            try {
                byte[] d = java.security.MessageDigest.getInstance(algo).digest(s.getBytes(StandardCharsets.UTF_8));
                StringBuilder b = new StringBuilder();
                for (byte x : d) b.append(String.format(java.util.Locale.ROOT, "%02x", x & 255));
                return b.toString();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        private int bump(String key) { return epochs.merge(key, 1, Integer::sum); }

        private boolean stale(String key, int epoch, int gen) {
            Integer cur = epochs.get(key);
            return cur == null || cur != epoch || gen != generation.get();
        }

        // ---------------------------------------------------------------- public operations

        /** Download (or reuse) every image for an article, then build the list thumbnail. */
        void download(final String articleUrl, final List<String> urls, final String hero) {
            final String key = key(articleUrl);
            final int epoch = bump(key);
            final int gen = generation.get();
            queue.execute(() -> {
                try {
                    runDownload(articleUrl, key, epoch, gen, urls, hero);
                } catch (Throwable t) {
                    if (!stale(key, epoch, gen)) {
                        js("window.imagesComplete(" + q(articleUrl) + "," + q("{\"key\":\"" + key
                                + "\",\"thumb\":false,\"stored\":0,\"failed\":" + urls.size() + ",\"bytes\":0}") + ")");
                    }
                }
            });
        }

        /** Keep only the thumbnail (creating it from the hero image if necessary). */
        void archive(final String articleUrl, final String hero) {
            final String key = key(articleUrl);
            final int epoch = bump(key);
            final int gen = generation.get();
            queue.execute(() -> {
                try {
                    if (stale(key, epoch, gen)) return;
                    File dir = new File(root, key);
                    File thumb = new File(dir, THUMB);
                    if (!thumb.isFile()) {
                        dir.mkdirs();
                        boolean made = false;
                        Map<String, String> map = loadMap(dir);
                        List<String> cands = new ArrayList<>();
                        if (hero != null && map.containsKey(hero)) cands.add(map.get(hero));
                        for (String f : map.values()) if (!cands.contains(f)) cands.add(f);
                        for (int i = 0; i < cands.size() && i < 4 && !made; i++) {
                            made = makeThumb(new File(dir, cands.get(i)), thumb);
                        }
                        if (!made && hero != null && (hero.startsWith("http://") || hero.startsWith("https://"))) {
                            try {
                                File f = fetch(hero, articleUrl, dir, new AtomicLong());
                                made = makeThumb(f, thumb);
                            } catch (Exception ignored) { }
                        }
                    }
                    if (stale(key, epoch, gen)) return;
                    long freed = deleteAllExcept(dir, THUMB);
                    js("window.imagesArchived(" + q(articleUrl) + ","
                            + q("{\"thumb\":" + thumb.isFile() + ",\"freed\":" + freed + "}") + ")");
                } catch (Throwable ignored) { }
            });
        }

        /** Remove everything stored for an article, thumbnail included. */
        void delete(final String articleUrl) {
            final String key = key(articleUrl);
            bump(key);
            queue.execute(() -> deleteRecursive(new File(root, key)));
        }

        /** JSON object: original image URL -> local file name. */
        String imageMap(String articleUrl) {
            File dir = new File(root, key(articleUrl));
            Map<String, String> map = loadMap(dir);
            return mapToJson(map);
        }

        /** Remove full-size images everywhere but keep thumbnails. */
        void clearAll() {
            generation.incrementAndGet();
            queue.execute(() -> {
                File[] dirs = root.listFiles();
                if (dirs != null) {
                    for (File d : dirs) if (d.isDirectory()) deleteAllExcept(d, THUMB);
                }
                js("window.offlineCleared()");
            });
        }

        /** Delete directories whose article no longer exists. */
        void cleanup(final Set<String> keep) {
            if (keep == null || keep.isEmpty()) return; // never wipe everything on an empty list
            queue.execute(() -> {
                File[] dirs = root.listFiles();
                if (dirs == null) return;
                long now = System.currentTimeMillis();
                for (File d : dirs) {
                    if (d.isDirectory() && !keep.contains(d.getName())
                            && now - d.lastModified() > ORPHAN_MIN_AGE_MS) {
                        deleteRecursive(d);
                    }
                }
            });
        }

        String stats() {
            long bytes = 0;
            int articles = 0;
            File[] dirs = root.listFiles();
            if (dirs != null) {
                for (File d : dirs) {
                    File[] fs = d.listFiles();
                    if (fs == null) continue;
                    boolean full = false;
                    for (File f : fs) {
                        bytes += f.length();
                        String n = f.getName();
                        if (!n.equals(THUMB) && !n.equals(MAP) && !n.endsWith(".tmp")) full = true;
                    }
                    if (full) articles++;
                }
            }
            return "{\"bytes\":" + bytes + ",\"articles\":" + articles + "}";
        }

        /** Serves /offline/<key>/<file> to the app WebView. */
        WebResourceResponse serve(String path) {
            try {
                while (path.startsWith("/")) path = path.substring(1);
                String[] parts = path.split("/");
                if (parts.length != 2) return notFound();
                String name = parts[1];
                if (!KEY_RE.matcher(parts[0]).matches() || !NAME_RE.matcher(name).matches() || name.startsWith(".")) {
                    return notFound();
                }
                String mime = mimeFor(name);
                File f = new File(new File(root, parts[0]), name);
                if (mime == null || !f.isFile()) return notFound();
                Map<String, String> headers = new HashMap<>();
                headers.put("Cache-Control", "no-cache");
                return new WebResourceResponse(mime, null, 200, "OK", headers, new FileInputStream(f));
            } catch (Exception e) {
                return notFound();
            }
        }

        private static WebResourceResponse notFound() {
            return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
                    new HashMap<String, String>(), new ByteArrayInputStream(new byte[0]));
        }

        // ---------------------------------------------------------------- download job

        private void runDownload(String articleUrl, final String key, final int epoch, final int gen,
                                 List<String> requested, String hero) throws Exception {
            if (stale(key, epoch, gen)) return;
            final File dir = new File(root, key);
            dir.mkdirs();

            final List<String> list = new ArrayList<>();
            for (String u : new LinkedHashSet<>(requested)) {
                if (u != null && (u.startsWith("http://") || u.startsWith("https://")) && list.size() < MAX_IMAGES) list.add(u);
            }
            final int total = list.size();

            final Map<String, String> have = new ConcurrentHashMap<>();
            long existing = 0;
            for (Map.Entry<String, String> e : loadMap(dir).entrySet()) {
                File f = new File(dir, e.getValue());
                if (f.isFile() && list.contains(e.getKey())) {
                    have.put(e.getKey(), e.getValue());
                    existing += f.length();
                }
            }

            final AtomicLong bytes = new AtomicLong(existing);
            final AtomicInteger done = new AtomicInteger(), failed = new AtomicInteger();
            final String referer = articleUrl;
            ExecutorService pool = Executors.newFixedThreadPool(3, daemon("pouch-image-fetch"));
            try {
                List<Future<?>> futures = new ArrayList<>();
                for (final String u : list) {
                    futures.add(pool.submit(() -> {
                        if (stale(key, epoch, gen)) return;
                        if (!have.containsKey(u)) {
                            try {
                                File f = fetch(u, referer, dir, bytes);
                                have.put(u, f.getName());
                            } catch (Exception e) {
                                failed.incrementAndGet();
                            }
                        }
                        int d = done.incrementAndGet();
                        if (!stale(key, epoch, gen)) {
                            js("window.imagesProgress(" + q(referer) + "," + d + "," + total + ")");
                        }
                    }));
                }
                for (Future<?> f : futures) {
                    try { f.get(); } catch (Exception ignored) { }
                }
            } finally {
                pool.shutdownNow();
            }
            if (stale(key, epoch, gen)) return;

            Map<String, String> finalMap = new LinkedHashMap<>();
            for (String u : list) if (have.containsKey(u)) finalMap.put(u, have.get(u));

            Set<String> keep = new HashSet<>(finalMap.values());
            keep.add(THUMB);
            keep.add(MAP);
            File[] files = dir.listFiles();
            if (files != null) for (File f : files) if (!keep.contains(f.getName())) f.delete();
            saveMap(dir, finalMap);

            File thumb = new File(dir, THUMB);
            List<String> cands = new ArrayList<>();
            if (hero != null && finalMap.containsKey(hero)) cands.add(finalMap.get(hero));
            for (String f : finalMap.values()) if (!cands.contains(f)) cands.add(f);
            boolean haveThumb = false;
            for (int i = 0; i < cands.size() && i < 6 && !haveThumb; i++) {
                haveThumb = makeThumb(new File(dir, cands.get(i)), thumb);
            }
            if (!haveThumb) haveThumb = thumb.isFile();

            if (stale(key, epoch, gen)) return;
            js("window.imagesComplete(" + q(articleUrl) + "," + q("{\"key\":\"" + key + "\",\"thumb\":" + haveThumb
                    + ",\"stored\":" + finalMap.size() + ",\"failed\":" + failed.get()
                    + ",\"bytes\":" + bytes.get() + "}") + ")");
        }

        /** Download one image into dir. Verifies the bytes really are an image. */
        private File fetch(String url, String referer, File dir, AtomicLong budget) throws IOException {
            URL u = new URL(url);
            HttpURLConnection c = null;
            try {
                for (int hop = 0; ; hop++) {
                    if (hop > 5) throw new IOException("Too many redirects");
                    String proto = u.getProtocol();
                    if (!"http".equals(proto) && !"https".equals(proto)) throw new IOException("Blocked protocol");
                    c = (HttpURLConnection) u.openConnection();
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(10000);
                    c.setReadTimeout(20000);
                    c.setRequestProperty("User-Agent", UA);
                    c.setRequestProperty("Referer", referer);
                    c.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8");
                    int code = c.getResponseCode();
                    if (code >= 300 && code < 400) {
                        String loc = c.getHeaderField("Location");
                        c.disconnect();
                        c = null;
                        if (loc == null) throw new IOException("Redirect without Location");
                        u = new URL(u, loc);
                        continue;
                    }
                    if (code != 200) throw new IOException("HTTP " + code);
                    break;
                }
                long declared = c.getContentLengthLong();
                if (declared > MAX_IMAGE_BYTES) throw new IOException("Image too large");
                ByteArrayOutputStream bos = new ByteArrayOutputStream(declared > 0 ? (int) declared : 32768);
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        bos.write(buf, 0, n);
                        if (bos.size() > MAX_IMAGE_BYTES) throw new IOException("Image too large");
                    }
                }
                byte[] data = bos.toByteArray();
                String ext = sniff(data);
                if (ext == null) throw new IOException("Not an image");
                if (budget.addAndGet(data.length) > MAX_ARTICLE_BYTES) {
                    budget.addAndGet(-data.length);
                    throw new IOException("Article image budget reached");
                }
                File out = new File(dir, fileStem(url) + "." + ext);
                File tmp = new File(dir, out.getName() + ".tmp");
                try (FileOutputStream fo = new FileOutputStream(tmp)) {
                    fo.write(data);
                }
                if (!tmp.renameTo(out)) {
                    tmp.delete();
                    budget.addAndGet(-data.length);
                    throw new IOException("Could not store image");
                }
                return out;
            } finally {
                if (c != null) c.disconnect();
            }
        }

        // ---------------------------------------------------------------- helpers

        static String sniff(byte[] b) {
            int n = b.length;
            if (n >= 3 && (b[0] & 255) == 0xFF && (b[1] & 255) == 0xD8 && (b[2] & 255) == 0xFF) return "jpg";
            if (n >= 8 && (b[0] & 255) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "png";
            if (n >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8') return "gif";
            if (n >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                    && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "webp";
            if (n >= 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p'
                    && b[8] == 'a' && b[9] == 'v' && b[10] == 'i' && b[11] == 'f') return "avif";
            if (n >= 2 && b[0] == 'B' && b[1] == 'M') return "bmp";
            return null;
        }

        static String mimeFor(String name) {
            String n = name.toLowerCase(java.util.Locale.ROOT);
            if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
            if (n.endsWith(".png")) return "image/png";
            if (n.endsWith(".gif")) return "image/gif";
            if (n.endsWith(".webp")) return "image/webp";
            if (n.endsWith(".avif")) return "image/avif";
            if (n.endsWith(".bmp")) return "image/bmp";
            return null;
        }

        /** Centre-cropped 160x128 JPEG. Returns false for missing, undecodable or icon-sized images. */
        private static boolean makeThumb(File src, File out) {
            Bitmap bmp = null, thumb = null;
            try {
                if (src == null || !src.isFile()) return false;
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(src.getPath(), bounds);
                if (bounds.outWidth < 100 || bounds.outHeight < 80) return false;
                int sample = 1;
                while (bounds.outWidth / (sample * 2) >= THUMB_W * 2 && bounds.outHeight / (sample * 2) >= THUMB_H * 2) sample *= 2;
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = sample;
                bmp = BitmapFactory.decodeFile(src.getPath(), opts);
                if (bmp == null) return false;
                thumb = Bitmap.createBitmap(THUMB_W, THUMB_H, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(thumb);
                canvas.drawColor(Color.WHITE);
                float scale = Math.max((float) THUMB_W / bmp.getWidth(), (float) THUMB_H / bmp.getHeight());
                float dw = bmp.getWidth() * scale, dh = bmp.getHeight() * scale;
                canvas.drawBitmap(bmp, null,
                        new RectF((THUMB_W - dw) / 2f, (THUMB_H - dh) / 2f, (THUMB_W + dw) / 2f, (THUMB_H + dh) / 2f),
                        new Paint(Paint.FILTER_BITMAP_FLAG));
                File tmp = new File(out.getParentFile(), THUMB + ".tmp");
                boolean ok;
                try (FileOutputStream fo = new FileOutputStream(tmp)) {
                    ok = thumb.compress(Bitmap.CompressFormat.JPEG, 72, fo);
                }
                if (!ok || !tmp.renameTo(out)) {
                    tmp.delete();
                    return false;
                }
                return true;
            } catch (Throwable t) { // includes OutOfMemoryError
                return false;
            } finally {
                if (bmp != null) bmp.recycle();
                if (thumb != null) thumb.recycle();
            }
        }

        private static boolean validName(String n) {
            return n != null && NAME_RE.matcher(n).matches() && !n.startsWith(".") && !n.equals(MAP) && !n.equals(THUMB);
        }

        private static Map<String, String> loadMap(File dir) {
            Map<String, String> m = new LinkedHashMap<>();
            File f = new File(dir, MAP);
            if (!f.isFile()) return m;
            try {
                String s = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                JSONObject o = new JSONObject(s);
                Iterator<String> it = o.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    String v = o.optString(k, "");
                    if (validName(v)) m.put(k, v);
                }
            } catch (Exception ignored) { }
            return m;
        }

        private static String mapToJson(Map<String, String> m) {
            StringBuilder b = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<String, String> e : m.entrySet()) {
                if (!first) b.append(',');
                first = false;
                b.append(JSONObject.quote(e.getKey())).append(':').append(JSONObject.quote(e.getValue()));
            }
            return b.append('}').toString();
        }

        private static void saveMap(File dir, Map<String, String> m) throws IOException {
            File tmp = new File(dir, MAP + ".tmp");
            try (FileOutputStream fo = new FileOutputStream(tmp)) {
                fo.write(mapToJson(m).getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(new File(dir, MAP))) {
                tmp.delete();
                throw new IOException("Could not write image map");
            }
        }

        /** Deletes everything in dir except one file name. Returns bytes freed. Removes dir if it ends up empty. */
        private static long deleteAllExcept(File dir, String keepName) {
            long freed = 0;
            File[] files = dir.listFiles();
            if (files == null) return 0;
            for (File f : files) {
                if (f.getName().equals(keepName)) continue;
                long len = f.length();
                if (f.isDirectory()) deleteRecursive(f);
                else if (f.delete()) freed += len;
            }
            String[] left = dir.list();
            if (left != null && left.length == 0) dir.delete();
            return freed;
        }

        private static void deleteRecursive(File f) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
            f.delete();
        }
    }

    // ---------------------------------------------------------------- backup / restore / share

    /** Result of the Android file picker started by Bridge.pickBackup(). */
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_BACKUP || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        new Thread(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Could not open the file");
                String text = BackupUtil.readCapped(in);
                js("window.backupLoaded(" + JSONObject.quote(displayName(uri)) + "," + JSONObject.quote(text) + ")");
            } catch (Exception | OutOfMemoryError e) {
                js("window.backupLoadFailed(" + JSONObject.quote(String.valueOf(e.getMessage())) + ")");
            }
        }).start();
    }

    private String displayName(Uri uri) {
        String name = "backup file";
        try (android.database.Cursor c = getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.isEmpty()) name = n;
            }
        } catch (Exception ignored) { }
        return name;
    }

    private void saveBackupFile(final String name, final String json) {
        new Thread(() -> {
            Uri uri = null;
            String error = null, savedAs = name;
            try {
                if (!BackupUtil.validFileName(name)) throw new IOException("Invalid file name");
                if (json == null || json.isEmpty()) throw new IOException("Nothing to save");
                byte[] data = json.getBytes(StandardCharsets.UTF_8);
                if (data.length > BackupUtil.MAX_BYTES) throw new IOException("Backup is too large");
                if (Build.VERSION.SDK_INT < 29) throw new IOException("Saving backups needs Android 10 or newer");
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, name);
                values.put(MediaStore.Downloads.MIME_TYPE, "application/json");
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                values.put(MediaStore.Downloads.IS_PENDING, 1);
                uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new IOException("Cannot create the file");
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) throw new IOException("Cannot open the file");
                    out.write(data);
                }
                values.clear();
                values.put(MediaStore.Downloads.IS_PENDING, 0);
                getContentResolver().update(uri, values, null, null);
                // Android renames the file if one with this name exists, so report the real name.
                try (android.database.Cursor c = getContentResolver().query(uri, new String[]{MediaStore.Downloads.DISPLAY_NAME}, null, null, null)) {
                    if (c != null && c.moveToFirst() && c.getString(0) != null) savedAs = c.getString(0);
                } catch (Exception ignored) { }
            } catch (Exception e) {
                error = String.valueOf(e.getMessage());
                if (uri != null) {
                    try { getContentResolver().delete(uri, null, null); } catch (Exception ignored) { }
                }
            }
            js("window.backupSaved(" + (error == null) + "," + JSONObject.quote(error == null ? savedAs : error) + ")");
        }).start();
    }

    /** Small, dependency-free helpers for backup files (unit-tested on a desktop JVM). */
    static final class BackupUtil {
        static final int MAX_BYTES = 20 * 1024 * 1024;
        private static final java.util.regex.Pattern NAME =
                java.util.regex.Pattern.compile("pouch-backup-\\d{4}-\\d{2}-\\d{2}\\.json");

        /** Only the exact name the page generates is accepted, so a page script cannot pick arbitrary file names. */
        static boolean validFileName(String name) {
            return name != null && NAME.matcher(name).matches();
        }

        /** Reads a UTF-8 text stream, refusing anything bigger than MAX_BYTES. */
        static String readCapped(InputStream in) throws IOException {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(65536);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) {
                bos.write(buf, 0, n);
                if (bos.size() > MAX_BYTES) throw new IOException("That file is larger than 20 MB, so it is not a Pouch backup");
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }

        static boolean isWebUrl(String url) {
            if (url == null || url.length() > 4000) return false;
            try {
                URL u = new URL(url);
                String p = u.getProtocol();
                String h = u.getHost();
                return ("http".equals(p) || "https".equals(p)) && h != null && !h.isEmpty();
            } catch (Exception e) {
                return false;
            }
        }
    }

    public class Bridge {
        @JavascriptInterface public void saveBackup(String name, String json) { saveBackupFile(name, json); }
        @JavascriptInterface public void pickBackup() {
            handler.post(() -> {
                try {
                    Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    pick.addCategory(Intent.CATEGORY_OPENABLE);
                    pick.setType("*/*");
                    startActivityForResult(pick, REQ_PICK_BACKUP);
                } catch (Exception e) {
                    js("window.backupLoadFailed(" + JSONObject.quote("No file picker is available") + ")");
                }
            });
        }
        @JavascriptInterface public void shareLink(final String url, final String title) {
            handler.post(() -> {
                try {
                    if (!BackupUtil.isWebUrl(url)) return;
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, url);
                    if (title != null && !title.isEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, title);
                    Intent chooser = Intent.createChooser(send, "Share link");
                    // Pouch accepts shared links itself, so keep it out of its own share list.
                    if (Build.VERSION.SDK_INT >= 24) {
                        chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, new ComponentName[]{new ComponentName(MainActivity.this, ShareActivity.class)});
                    }
                    startActivity(chooser);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Could not open the share list", Toast.LENGTH_SHORT).show();
                }
            });
        }
        @JavascriptInterface public String articleKey(String url) { return url == null ? "" : OfflineStore.key(url); }
        @JavascriptInterface public void downloadImages(String url, String urlsJson, String hero) {
            if (url == null || urlsJson == null) return;
            try {
                JSONArray arr = new JSONArray(urlsJson);
                List<String> list = new ArrayList<>();
                for (int i = 0; i < arr.length() && i < 500; i++) list.add(arr.getString(i));
                offline.download(url, list, hero);
            } catch (Exception ignored) { }
        }
        @JavascriptInterface public void archiveImages(String url, String hero) { if (url != null) offline.archive(url, hero); }
        @JavascriptInterface public void deleteImages(String url) { if (url != null) offline.delete(url); }
        @JavascriptInterface public String imageMap(String url) { return url == null ? "{}" : offline.imageMap(url); }
        @JavascriptInterface public String offlineStats() { return offline.stats(); }
        @JavascriptInterface public void clearOfflineImages() { offline.clearAll(); }
        @JavascriptInterface public void cleanupOfflineImages(String keysJson) {
            if (keysJson == null) return;
            try {
                JSONArray arr = new JSONArray(keysJson);
                Set<String> keep = new HashSet<>();
                for (int i = 0; i < arr.length(); i++) keep.add(arr.getString(i));
                offline.cleanup(keep);
            } catch (Exception ignored) { }
        }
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
        if (offline != null) offline.clearSink(offlineSink);
        if (ui != null) ui.destroy();
        super.onDestroy();
    }
}
