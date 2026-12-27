package com.dsh.walklog;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private WebView web;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private static final String HOST = "walklog.local";
    private static final String URL_INDEX = "https://" + HOST + "/index.html";
    private static final String URL_PHOTO = "https://" + HOST + "/photo/";
    private static final int BG_DARK = 0xFF0E1412;
    private static final int BG_LIGHT = 0xFFF2F6F3;
    private static final int REQ_PICK_PHOTO = 2001;
    private static final int REQ_IMPORT_BACKUP = 2002;
    private ValueCallback<Uri[]> pendingPick = null;
    private String pendingPhotoTarget = "";        // "active" 或 记录 id
    private String pendingBackupMode = "";        // import
    private long photoSeq = 1;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        w.setStatusBarColor(BG_DARK);
        w.setNavigationBarColor(BG_DARK);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG_DARK);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        web = new WebView(this);
        web.setBackgroundColor(BG_DARK);
        web.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setTextZoom(100);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        if (Build.VERSION.SDK_INT >= 19) WebView.setWebContentsDebuggingEnabled(false);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                return serve(req.getUrl().toString());
            }
            @Override
            @SuppressWarnings("deprecation")
            public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
                return serve(url);
            }
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                return handleNav(req.getUrl().toString());
            }
            @Override
            @SuppressWarnings("deprecation")
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleNav(url);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (pendingPick != null) pendingPick.onReceiveValue(null);
                pendingPick = cb;
                try {
                    Intent i;
                    if ("import".equals(pendingBackupMode)) {
                        i = new Intent(Intent.ACTION_GET_CONTENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("*/*");
                        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "application/octet-stream"});
                        startActivityForResult(Intent.createChooser(i, "选择备份文件"), REQ_IMPORT_BACKUP);
                    } else {
                        i = new Intent(Intent.ACTION_GET_CONTENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("image/*");
                        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                        startActivityForResult(Intent.createChooser(i, "选择照片"), REQ_PICK_PHOTO);
                    }
                } catch (Exception e) {
                    pendingPick = null;
                    pendingBackupMode = "";
                    return false;
                }
                return true;
            }
        });

        web.addJavascriptInterface(new Bridge(), "Native");
        web.addJavascriptInterface(new ThemeBridge(), "AndroidBridge");
        root.addView(web);
        setContentView(root);
        web.loadUrl(URL_INDEX);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_PICK_PHOTO || req == REQ_IMPORT_BACKUP) {
            ValueCallback<Uri[]> cb = pendingPick;
            pendingPick = null;
            try {
                if (req == REQ_IMPORT_BACKUP) {
                    if (res == RESULT_OK && data != null && data.getData() != null) {
                        final String u = data.getData().toString();
                        pool.execute(new Runnable() {
                            public void run() { doImportBackup(u); }
                        });
                    }
                    if (cb != null) cb.onReceiveValue(null);
                    pendingBackupMode = "";
                    return;
                }
                // 照片：不让 WebView 去读大图，直接在原生里压缩保存，再回调页面
                JSONArray uris = new JSONArray();
                if (res == RESULT_OK && data != null) {
                    if (data.getClipData() != null) {
                        int n = data.getClipData().getItemCount();
                        for (int i = 0; i < n; i++) uris.put(data.getClipData().getItemAt(i).getUri().toString());
                    } else if (data.getData() != null) {
                        uris.put(data.getData().toString());
                    }
                }
                if (cb != null) cb.onReceiveValue(null);
                if (uris.length() > 0) {
                    final JSONArray list = uris;
                    final String target = pendingPhotoTarget;
                    pool.execute(new Runnable() {
                        public void run() { doImportPhotos(list, target); }
                    });
                }
                pendingPhotoTarget = "";
            } catch (Exception e) {
                try { if (cb != null) cb.onReceiveValue(null); } catch (Exception ignored) {}
            }
            return;
        }
        super.onActivityResult(req, res, data);
    }

    @Override
    protected void onResume() {
        super.onResume();
        evalJs("window.__onResume && window.__onResume()");
    }

    private void evalJs(final String js) {
        runOnUiThread(new Runnable() {
            public void run() {
                if (web != null) web.evaluateJavascript(js, null);
            }
        });
    }

    /* ---------------- JS ↔ 原生 ---------------- */

    private class Bridge {

        @JavascriptInterface
        public String state() { return Tracker.get(MainActivity.this).state().toString(); }

        @JavascriptInterface
        public String stateBrief() { return Tracker.get(MainActivity.this).stateBrief().toString(); }

        @JavascriptInterface
        public String path() { return Tracker.get(MainActivity.this).pathJson(); }

        @JavascriptInterface
        public String start(String profileJson) {
            try {
                JSONObject p = new JSONObject(profileJson);
                return Tracker.get(MainActivity.this).start(p).toString();
            } catch (Exception e) {
                return Tracker.get(MainActivity.this).state().toString();
            }
        }

        @JavascriptInterface
        public String pause() { return Tracker.get(MainActivity.this).pause().toString(); }

        @JavascriptInterface
        public String resume() { return Tracker.get(MainActivity.this).resume().toString(); }

        @JavascriptInterface
        public String stop(boolean save) { return Tracker.get(MainActivity.this).stop(save).toString(); }

        @JavascriptInterface
        public String recoverInfo() { return Tracker.get(MainActivity.this).recoverInfo().toString(); }

        @JavascriptInterface
        public String recoverContinue() { return Tracker.get(MainActivity.this).recoverContinue().toString(); }

        @JavascriptInterface
        public String recoverFinish(boolean save) { return Tracker.get(MainActivity.this).recoverFinish(save).toString(); }

        @JavascriptInterface
        public String history() { return Tracker.get(MainActivity.this).historyJson(); }

        @JavascriptInterface
        public String detail(String id) { return Tracker.get(MainActivity.this).detailJson(id).toString(); }

        @JavascriptInterface
        public String remove(String id) { return Tracker.get(MainActivity.this).deleteJson(id); }

        @JavascriptInterface
        public String update(String id, String patchJson) {
            try {
                return Tracker.get(MainActivity.this).updateWalk(id, new JSONObject(patchJson)).toString();
            } catch (Exception e) {
                return Tracker.get(MainActivity.this).detailJson(id).toString();
            }
        }

        @JavascriptInterface
        public String profile() { return Tracker.get(MainActivity.this).profileJson().toString(); }

        @JavascriptInterface
        public String saveProfile(String json) {
            try {
                JSONObject p = new JSONObject(json);
                Tracker.get(MainActivity.this).saveProfile(p);
                return p.toString();
            } catch (Exception e) {
                return Tracker.get(MainActivity.this).profileJson().toString();
            }
        }

        @JavascriptInterface
        public String permissions() {
            JSONObject o = new JSONObject();
            try {
                o.put("fine", granted(Manifest.permission.ACCESS_FINE_LOCATION));
                o.put("coarse", granted(Manifest.permission.ACCESS_COARSE_LOCATION));
                o.put("loc", granted(Manifest.permission.ACCESS_FINE_LOCATION)
                        || granted(Manifest.permission.ACCESS_COARSE_LOCATION));
                o.put("activity", Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACTIVITY_RECOGNITION));
                o.put("notif", Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS));
                o.put("media", Tracker.get(MainActivity.this).mediaAccess());
                o.put("sdk", Build.VERSION.SDK_INT);
            } catch (Exception ignored) {}
            return o.toString();
        }

        @JavascriptInterface
        public void request(final String which) {
            runOnUiThread(new Runnable() {
                public void run() {
                    if ("loc".equals(which)) {
                        requestPermissions(new String[]{
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION}, 101);
                    } else if ("activity".equals(which)) {
                        if (Build.VERSION.SDK_INT >= 29) {
                            requestPermissions(new String[]{Manifest.permission.ACTIVITY_RECOGNITION}, 102);
                        }
                    } else if ("notif".equals(which)) {
                        if (Build.VERSION.SDK_INT >= 33) {
                            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 103);
                        }
                    }
                }
            });
        }

        @JavascriptInterface
        public void openLocationSettings() {
            runOnUiThread(new Runnable() {
                public void run() {
                    try {
                        startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Exception ignored) {}
                }
            });
        }

        /** 打开系统「通知使用权」设置：授权给本 App 后就能记录正在播放的歌 */
        @JavascriptInterface
        public void openMediaAccessSettings() {
            runOnUiThread(new Runnable() {
                public void run() {
                    try {
                        startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Exception ignored) {}
                }
            });
        }

        @JavascriptInterface
        public void toast(final String msg) {
            runOnUiThread(new Runnable() {
                public void run() {
                    android.widget.Toast.makeText(MainActivity.this, msg, android.widget.Toast.LENGTH_SHORT).show();
                }
            });
        }

        /** 最近一次已知位置（用于待机页显示附近位置） */
        @JavascriptInterface
        public String currentLocation() {
            return Tracker.get(MainActivity.this).currentLocation().toString();
        }

        /* ---- 天气 / 地名 ---- */

        @JavascriptInterface
        public void fetchEnv(final double lat, final double lng) {
            pool.execute(new Runnable() {
                public void run() {
                    JSONObject env = Tracker.fetchEnv(lat, lng);
                    evalJs("window.__onEnv && window.__onEnv(" + env.toString() + ")");
                }
            });
        }

        @JavascriptInterface
        public String applyEnv(String envJson) {
            try { return Tracker.get(MainActivity.this).applyEnv(new JSONObject(envJson)).toString(); }
            catch (Exception e) { return Tracker.get(MainActivity.this).stateBrief().toString(); }
        }

        @JavascriptInterface
        public String applyEnvToWalk(String id, String envJson) {
            try { return Tracker.get(MainActivity.this).applyEnvToWalk(id, new JSONObject(envJson)).toString(); }
            catch (Exception e) { return Tracker.get(MainActivity.this).detailJson(id).toString(); }
        }

        /* ---- 照片 ---- */

        /** 打开系统相册/文件选择器选照片。target = "active" 或记录 id */
        @JavascriptInterface
        public void pickPhotos(final String target) {
            runOnUiThread(new Runnable() {
                public void run() {
                    pendingPhotoTarget = target == null ? "active" : target;
                    pendingBackupMode = "";
                    try {
                        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("image/*");
                        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                        startActivityForResult(Intent.createChooser(i, "选择照片"), REQ_PICK_PHOTO);
                    } catch (Exception e) {
                        pendingPick = null;
                        toast("打不开相册");
                    }
                }
            });
        }

        /** 供页面/测试直接传入 uri 列表导入照片；完成后回调 window.__onPhotos(target, savedArray) */
        @JavascriptInterface
        public void importPhotoUris(String urisJson, final String target) {
            try {
                JSONArray arr = new JSONArray(urisJson);
                final JSONArray list = new JSONArray();
                for (int i = 0; i < arr.length(); i++) list.put(arr.optString(i));
                final String tg = target == null ? "active" : target;
                pool.execute(new Runnable() {
                    public void run() { doImportPhotos(list, tg); }
                });
            } catch (Exception e) {
                toast("照片导入失败");
            }
        }

        /** 从历史记录里删一张照片 */
        @JavascriptInterface
        public String removePhoto(String id, String name) {
            try {
                Tracker t = Tracker.get(MainActivity.this);
                JSONObject w = t.detailJson(id);
                if (w == null) return "{}";
                JSONArray old = w.optJSONArray("photos");
                JSONArray n = new JSONArray();
                if (old != null) {
                    for (int i = 0; i < old.length(); i++) {
                        if (!old.optString(i).equals(name)) n.put(old.optString(i));
                    }
                }
                JSONObject patch = new JSONObject();
                patch.put("photos", n);
                PhotoStore.delete(MainActivity.this, name);
                return t.updateWalk(id, patch).toString();
            } catch (Exception e) { return "{}"; }
        }

        /* ---- 备份 / 导出 ---- */

        /** 导出 JSON 到「下载」目录，回调 window.__onBackupSaved(path) */
        @JavascriptInterface
        public void exportBackup() {
            pool.execute(new Runnable() {
                public void run() {
                    String json = Tracker.get(MainActivity.this).exportJson();
                    String name = "散步记备份-" + today() + ".json";
                    String where = "";
                    try {
                        if (Build.VERSION.SDK_INT >= 29) {
                            ContentValues cv = new ContentValues();
                            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                            cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
                            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                            if (uri == null) throw new Exception("无法创建文件");
                            OutputStream os = getContentResolver().openOutputStream(uri);
                            os.write(json.getBytes("UTF-8"));
                            os.flush(); os.close();
                            where = "下载/" + name;
                        } else {
                            java.io.File dir = getExternalFilesDir(null);
                            java.io.File f = new java.io.File(dir, name);
                            java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                            fo.write(json.getBytes("UTF-8"));
                            fo.close();
                            where = f.getAbsolutePath();
                        }
                    } catch (Exception e) {
                        where = "";
                    }
                    evalJs("window.__onBackupSaved && window.__onBackupSaved(" + JSONObject.quote(where) + ")");
                }
            });
        }

        /** 选择备份文件导入 */
        @JavascriptInterface
        public void pickBackupFile() {
            runOnUiThread(new Runnable() {
                public void run() {
                    pendingBackupMode = "import";
                    pendingPhotoTarget = "";
                    try {
                        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("*/*");
                        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "application/octet-stream"});
                        startActivityForResult(Intent.createChooser(i, "选择备份文件"), REQ_IMPORT_BACKUP);
                    } catch (Exception e) {
                        pendingPick = null; pendingBackupMode = "";
                        toast("打不开文件选择器");
                    }
                }
            });
        }

        /** 读取选中的备份文件并导入；回调 window.__onImportResult(result) */
        @JavascriptInterface
        public void importBackupUri(final String uriStr) {
            pool.execute(new Runnable() {
                public void run() { doImportBackup(uriStr); }
            });
        }
    }

    /* ---------------- 后台任务：照片导入 / 备份导入 ---------------- */

    private void doImportPhotos(JSONArray uris, String target) {
        try {
            final String tg = target == null || target.isEmpty() ? "active" : target;
            JSONArray saved = new JSONArray();
            Tracker t = Tracker.get(this);
            JSONArray existing;
            if (!"active".equals(tg)) {
                JSONObject w = t.detailJson(tg);
                existing = w == null ? null : w.optJSONArray("photos");
            } else {
                existing = t.activePhotos();
            }
            int baseId = (int) (System.currentTimeMillis() % 100000L) * 100 + (int) (photoSeq++ % 99);
            for (int i = 0; i < uris.length(); i++) {
                String name = PhotoStore.importUri(this, Uri.parse(uris.optString(i)), baseId + i);
                if (name != null) saved.put(name);
            }
            if ("active".equals(tg)) {
                for (int i = 0; i < saved.length(); i++) t.addActivePhoto(saved.optString(i));
            } else if (saved.length() > 0) {
                JSONArray merged = new JSONArray();
                if (existing != null) for (int i = 0; i < existing.length(); i++) merged.put(existing.optString(i));
                for (int i = 0; i < saved.length(); i++) merged.put(saved.optString(i));
                JSONObject patch = new JSONObject();
                try { patch.put("photos", merged); } catch (Exception ignored) {}
                t.updateWalk(tg, patch);
            }
            evalJs("window.__onPhotos && window.__onPhotos(" + JSONObject.quote(tg) + "," + saved.toString() + ")");
        } catch (Throwable e) {
            evalJs("window.__onPhotos && window.__onPhotos(" + JSONObject.quote(target == null ? "active" : target) + ",[])");
        }
    }

    private void doImportBackup(String uriStr) {
        String result;
        try {
            InputStream in = getContentResolver().openInputStream(Uri.parse(uriStr));
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            String text = new String(bos.toByteArray(), "UTF-8");
            result = Tracker.get(this).importJson(text).toString();
        } catch (Exception e) {
            result = "{\"error\":\"读取备份文件失败\"}";
        }
        evalJs("window.__onImportResult && window.__onImportResult(" + result + ")");
    }

    private String today() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        return String.format(java.util.Locale.US, "%04d%02d%02d",
                c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1,
                c.get(java.util.Calendar.DAY_OF_MONTH));
    }

    private boolean granted(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] grant) {
        super.onRequestPermissionsResult(req, perms, grant);
        evalJs("window.__onPermResult && window.__onPermResult(" + req + ")");
    }

    /* ---------------- 状态栏跟随深浅主题 ---------------- */

    private void applyBars(String theme) {
        boolean light = "light".equals(theme);
        int bg = light ? BG_LIGHT : BG_DARK;
        Window w = getWindow();
        w.setStatusBarColor(bg);
        w.setNavigationBarColor(bg);
        if (Build.VERSION.SDK_INT >= 23) {
            int flags = w.getDecorView().getSystemUiVisibility();
            if (light) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            w.getDecorView().setSystemUiVisibility(flags);
        }
        FrameLayout root = (FrameLayout) findViewById(android.R.id.content);
        View child = root != null && root.getChildCount() > 0 ? root.getChildAt(0) : null;
        if (child != null) child.setBackgroundColor(bg);
        if (web != null) web.setBackgroundColor(bg);
    }

    class ThemeBridge {
        @JavascriptInterface
        public void setTheme(final String theme) {
            runOnUiThread(new Runnable() {
                public void run() { applyBars(theme); }
            });
        }
    }

    /* ---------------- 资源与导航 ---------------- */

    private boolean handleNav(String url) {
        if (url != null && (url.startsWith("https://" + HOST) || url.startsWith(URL_PHOTO))) return false;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception ignored) { }
        return true;
    }

    private WebResourceResponse serve(String url) {
        if (url == null) return null;
        if (url.startsWith(URL_PHOTO)) {
            // 照片：https://walklog.local/photo/<name>
            String name = url.substring(URL_PHOTO.length());
            int q = name.indexOf('?');
            if (q >= 0) name = name.substring(0, q);
            try {
                java.io.File f = PhotoStore.file(this, name);
                if (!f.isFile()) return notFound();
                InputStream in = new java.io.FileInputStream(f);
                Map<String, String> headers = new HashMap<>();
                headers.put("Cache-Control", "max-age=31536000");
                return new WebResourceResponse("image/jpeg", null, 200, "OK", headers, in);
            } catch (Exception e) {
                return notFound();
            }
        }
        if (!url.startsWith("https://" + HOST + "/")) return null;
        String path = url.substring(("https://" + HOST + "/").length());
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        if (path.isEmpty()) path = "index.html";
        if (path.contains("..") || path.startsWith("/")) return notFound();
        try {
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-store");
            InputStream in = getAssets().open(path);
            return new WebResourceResponse(mimeOf(path), "utf-8", 200, "OK", headers, in);
        } catch (Exception e) {
            return notFound();
        }
    }

    private WebResourceResponse notFound() {
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found",
                new HashMap<String, String>(), new ByteArrayInputStream("404".getBytes()));
    }

    private String mimeOf(String p) {
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".js")) return "application/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".png")) return "image/png";
        return "application/octet-stream";
    }

    @Override
    public void onBackPressed() {
        if (web != null) {
            web.evaluateJavascript(
                    "(function(){try{return window.__goBack&&window.__goBack()?'1':'0'}catch(e){return '0'}})()",
                    new ValueCallback<String>() {
                        @Override
                        public void onReceiveValue(String value) {
                            if (!"\"1\"".equals(value) && !"1".equals(value)) {
                                MainActivity.super.onBackPressed();
                            }
                        }
                    });
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        pool.shutdownNow();
        if (web != null) {
            web.removeJavascriptInterface("Native");
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
