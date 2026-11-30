package com.pouch.reader;

import android.app.Activity;
import android.os.Bundle;
import android.webkit.*;
import android.content.*;
import android.os.Handler;
import android.os.Looper;
import android.net.Uri;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewClientCompat;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    private WebView ui, extractor;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final String HOME = "https://appassets.androidplatform.net/live/index.html";
    private boolean ready = false;
    private final java.util.ArrayDeque<String> captureQueue = new java.util.ArrayDeque<>();
    private boolean capturing = false;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new WebView(this);
        setContentView(ui);
        ui.getSettings().setJavaScriptEnabled(true);
        ui.getSettings().setDomStorageEnabled(true);
        ui.getSettings().setAllowFileAccess(false);
        ui.getSettings().setAllowContentAccess(false);
        ui.addJavascriptInterface(new Bridge(), "PouchNative");
        WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
            .addPathHandler("/live/", path -> {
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
                if (HOME.equals(url)) {
                    ready = true;
                    deliverPending();
                }
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if (!HOME.equals(r.getUrl().toString())) {
                    startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl()));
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
    private void enqueueCapture(String url) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return;
        captureQueue.add(url);
        if (!capturing) nextCapture();
    }
    private void nextCapture() {
        String url = captureQueue.poll();
        if (url == null) { capturing = false; return; }
        capturing = true;
        if (extractor != null) { extractor.destroy(); extractor = null; }
        extractor = new WebView(this);
        extractor.getSettings().setJavaScriptEnabled(true);
        extractor.getSettings().setDomStorageEnabled(true);
        extractor.getSettings().setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        extractor.setWebViewClient(new WebViewClient() {
            private boolean extracted = false;
            @Override public void onPageFinished(WebView view, String page) {
                if (extracted) return;
                extracted = true;
                handler.postDelayed(() -> {
                    if (extractor != view) return;
                    String script = "(function(){try{" +
                        "let root=document.querySelector('article')||document.querySelector('main');" +
                        "if(!root){let nodes=[...document.querySelectorAll('section,div')];root=nodes.filter(x=>x.querySelectorAll('p').length>=3).sort((a,b)=>b.innerText.length-a.innerText.length)[0]||document.body;}" +
                        "let copy=root.cloneNode(true);copy.querySelectorAll('script,style,nav,footer,header,aside,form,iframe,button,svg').forEach(x=>x.remove());" +
                        "copy.querySelectorAll('*').forEach(x=>{[...x.attributes].forEach(a=>{if(a.name.startsWith('on')||a.name==='style'||a.name==='srcset')x.removeAttribute(a.name)});if(x.tagName==='IMG'){let s=x.getAttribute('src')||x.getAttribute('data-src');if(s){try{x.src=new URL(s,document.baseURI).href}catch(e){}}}if(x.tagName==='A'){try{x.href=new URL(x.getAttribute('href'),document.baseURI).href}catch(e){}}});" +
                        "let title=document.querySelector('meta[property=\\\"og:title\\\"]')?.content||document.title||location.hostname;" +
                        "let image=document.querySelector('meta[property=\\\"og:image\\\"]')?.content||root.querySelector('img')?.src||'';" +
                        "return JSON.stringify({url:location.href,title:title,image:image,html:copy.innerHTML,text:copy.innerText||'',site:location.hostname});" +
                        "}catch(e){return JSON.stringify({error:String(e)})}})()";
                    view.evaluateJavascript(script, result -> {
                        try {
                            String decoded = new JSONArray("[" + result + "]").getString(0);
                            js("window.captureComplete(" + JSONObject.quote(url) + "," + JSONObject.quote(decoded) + ")");
                        } catch (Exception e) { js("window.captureFailed(" + JSONObject.quote(url) + ")"); }
                        nextCapture();
                    });
                }, 1800);
            }
            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) { js("window.captureFailed(" + JSONObject.quote(url) + ")"); nextCapture(); }
            }
        });
        extractor.loadUrl(url);
    }
    public class Bridge {
        @JavascriptInterface public void capture(String url) { handler.post(() -> enqueueCapture(url)); }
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
    @Override protected void onDestroy() { if (extractor != null) extractor.destroy(); if (ui != null) ui.destroy(); super.onDestroy(); }
}
