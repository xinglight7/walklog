package com.dsh.walklog;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * 单例：整个进程共享的一次散步状态（服务、界面都通过它读写）。
 */
public class Tracker {
    private static Tracker instance;
    private final Walker walker = new Walker();
    private final Store store;
    private final Context ctx;
    private boolean serviceOn = false;

    private Tracker(Context c) {
        ctx = c.getApplicationContext();
        store = new Store(ctx);
    }

    public static synchronized Tracker get(Context c) {
        if (instance == null) instance = new Tracker(c);
        return instance;
    }

    public Walker walker() { return walker; }
    public Context ctx() { return ctx; }

    public synchronized boolean isRunning() { return walker.isActive(); }
    public synchronized boolean serviceOn() { return serviceOn; }
    public synchronized void setServiceOn(boolean on) { serviceOn = on; }

    /* ---------------- 开始 / 暂停 / 继续 / 结束 ---------------- */

    public synchronized JSONObject start(JSONObject profile) {
        JSONObject p = profile == null ? store.profile() : profile;
        if (profile != null) store.setProfile(profile);
        walker.configure(p.optDouble("h", 170), p.optDouble("w", 60), p.optString("s", "m"));
        walker.start(System.currentTimeMillis());
        store.setActive(walker.snapshot().toString());
        startService(TrackService.ACTION_START);
        return state();
    }

    public synchronized JSONObject pause() {
        if (!walker.isActive()) return state();
        walker.pause(System.currentTimeMillis());
        store.setActive(walker.snapshot().toString());
        startService(TrackService.ACTION_PAUSE);
        return state();
    }

    public synchronized JSONObject resume() {
        if (!walker.isActive()) return state();
        walker.resume(System.currentTimeMillis());
        store.setActive(walker.snapshot().toString());
        startService(TrackService.ACTION_RESUME);
        return state();
    }

    /** 结束并保存。save=false 则丢弃。 */
    public synchronized JSONObject stop(boolean save) {
        JSONObject rec = null;
        if (walker.isActive()) {
            rec = walker.finish(System.currentTimeMillis());
            if (save) store.addWalk(rec);
        }
        store.setActive("");
        stopService();
        JSONObject r = new JSONObject();
        try {
            if (rec != null) r.put("record", rec);
            r.put("state", state());
        } catch (Exception ignored) {}
        return r;
    }

    public synchronized void persistSnapshot() {
        if (walker.isActive()) store.setActive(walker.snapshot().toString());
    }

    /** 只有未暂停时才需要定位；暂停时服务停止 GPS 和计步 */
    public synchronized boolean shouldLocate() {
        return walker.isActive() && !walker.isPaused();
    }

    private void startService(String action) {
        Intent i = new Intent(ctx, TrackService.class).setAction(action);
        try {
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
        } catch (Throwable ignored) {}
    }

    private void stopService() {
        try { ctx.stopService(new Intent(ctx, TrackService.class)); } catch (Throwable ignored) {}
        serviceOn = false;
    }

    /* ---------------- 快照恢复 ---------------- */

    public synchronized boolean hasRecoverable() {
        if (walker.isActive()) return false;
        String a = store.active();
        if (a.isEmpty()) return false;
        try { return new JSONObject(a).optBoolean("active", false); } catch (Exception e) { return false; }
    }

    public synchronized JSONObject recoverInfo() {
        JSONObject o = new JSONObject();
        try {
            JSONObject snap = new JSONObject(store.active());
            o.put("start", snap.optLong("start", 0));
            o.put("dist", snap.optDouble("dist", 0));
            o.put("steps", snap.optDouble("steps", 0));
            o.put("pts", snap.optJSONArray("pts") == null ? 0 : snap.optJSONArray("pts").length());
        } catch (Exception ignored) {}
        return o;
    }

    public synchronized JSONObject recoverContinue() {
        String a = store.active();
        try {
            JSONObject snap = new JSONObject(a);
            if (walker.restore(snap)) {
                JSONObject p = store.profile();
                walker.configure(p.optDouble("h", 170), p.optDouble("w", 60), p.optString("s", "m"));
                walker.resumeClock(System.currentTimeMillis());
                store.setActive(walker.snapshot().toString());
                startService(walker.isPaused() ? TrackService.ACTION_PAUSE : TrackService.ACTION_RESUME);
            }
        } catch (Exception ignored) {}
        return state();
    }

    public synchronized JSONObject recoverFinish(boolean save) {
        String a = store.active();
        JSONObject rec = null;
        try {
            JSONObject snap = new JSONObject(a);
            if (walker.restore(snap)) {
                JSONObject p = store.profile();
                walker.configure(p.optDouble("h", 170), p.optDouble("w", 60), p.optString("s", "m"));
                // 用最后保存快照的时刻收尾（而不是最后一次收到定位的时刻），这样停下没动时的时间也算上
                long endAt = snap.has("savedAt") ? snap.optLong("savedAt", 0) : snap.optLong("last", System.currentTimeMillis());
                if (endAt <= 0) endAt = System.currentTimeMillis();
                rec = walker.finish(endAt);
            }
        } catch (Exception ignored) {}
        if (save && rec != null) {
            try { store.addWalk(rec); } catch (Exception ignored) {}
        }
        store.setActive("");
        JSONObject r = new JSONObject();
        try {
            if (rec != null) r.put("record", rec);
            r.put("state", state());
        } catch (Exception ignored) {}
        return r;
    }

    /* ---------------- 当前状态 ---------------- */

    /** 轮询用的轻量状态：不含轨迹点 */
    public synchronized JSONObject stateBrief() {
        JSONObject o = walker.state(System.currentTimeMillis(), false);
        fillEnvFlags(o);
        return o;
    }

    public synchronized JSONObject state() {
        JSONObject o = walker.state(System.currentTimeMillis());
        fillEnvFlags(o);
        return o;
    }

    private void fillEnvFlags(JSONObject o) {
        try {
            android.location.LocationManager lm =
                    (android.location.LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
            o.put("gpsOn", lm != null && lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER));
            o.put("locOn", lm != null && (Build.VERSION.SDK_INT < 28 || lm.isLocationEnabled()));
        } catch (Exception ignored) {}
        try {
            o.put("running", walker.isActive());
            o.put("recoverable", hasRecoverable());
            o.put("mediaAccess", mediaAccess());
        } catch (Exception ignored) {}
    }

    public boolean mediaAccess() {
        try {
            if (Build.VERSION.SDK_INT >= 27) {
                NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                return nm != null && nm.isNotificationListenerAccessGranted(
                        new ComponentName(ctx, NowPlayingService.class));
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public synchronized String pathJson() {
        return walker.path().toString();
    }

    /* ---------------- 照片 ---------------- */

    public synchronized JSONObject addActivePhoto(String name) {
        walker.addPhoto(name);
        persistSnapshot();
        return stateBrief();
    }

    public synchronized JSONArray activePhotos() {
        return walker.photoList();
    }

    /* ---------------- 天气 / 地点（联网，失败不影响记录） ---------------- */

    /** 当前（最近一次已知）位置：用来在待机页显示「附近位置」；拿不到返回空对象 */
    @SuppressWarnings("MissingPermission")
    public synchronized JSONObject currentLocation() {
        JSONObject o = new JSONObject();
        try {
            android.location.LocationManager lm =
                    (android.location.LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return o;
            boolean fine = ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
            boolean coarse = ctx.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (!fine && !coarse) return o;
            android.location.Location best = null;
            String[] provs = fine
                    ? new String[]{android.location.LocationManager.GPS_PROVIDER, android.location.LocationManager.NETWORK_PROVIDER}
                    : new String[]{android.location.LocationManager.NETWORK_PROVIDER};
            for (String p : provs) {
                try {
                    android.location.Location l = lm.getLastKnownLocation(p);
                    if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                } catch (Throwable ignored) {}
            }
            if (best != null) {
                long age = System.currentTimeMillis() - best.getTime();
                if (age >= 0 && age < 30 * 60 * 1000L) {
                    o.put("la", best.getLatitude());
                    o.put("ln", best.getLongitude());
                }
            }
        } catch (Throwable ignored) {}
        return o;
    }

    /** 同步请求（在后台线程调用）。返回 {"wx":{t,code,text},"place":"..."}，都拿不到时返回空对象 */
    public static JSONObject fetchEnv(double lat, double lng) {
        JSONObject out = new JSONObject();
        try {
            // 天气：Open-Meteo（免费、无需 key）
            String u = "https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lng
                    + "&current=temperature_2m,weather_code&timezone=auto";
            String s = httpGet(u, 8000);
            if (s != null) {
                JSONObject j = new JSONObject(s);
                JSONObject cur = j.optJSONObject("current");
                if (cur != null) {
                    JSONObject w = new JSONObject();
                    double t = cur.optDouble("temperature_2m");
                    int code = cur.optInt("weather_code", -1);
                    w.put("t", Math.round(t * 10.0) / 10.0);
                    w.put("code", code);
                    w.put("text", wmoText(code));
                    out.put("wx", w);
                }
            }
        } catch (Exception ignored) {}
        try {
            // 地名：高德网页反查（无需 key）
            String u = "https://ditu.amap.com/service/regeo?longitude=" + lng + "&latitude=" + lat
                    + "&poitype=&radius=500&extensions=base&batch=false&roadlevel=1";
            String s = httpGet(u, 8000);
            if (s != null) {
                JSONObject j = new JSONObject(s);
                JSONObject d = j.optJSONObject("data");
                if (d != null) {
                    String dist = d.optString("district", "");
                    String city = d.optString("city", "");
                    JSONArray roads = d.optJSONArray("road_list");
                    String road = "";
                    if (roads != null && roads.length() > 0) {
                        road = roads.optJSONObject(0) == null ? "" : roads.optJSONObject(0).optString("name", "");
                    }
                    StringBuilder sb = new StringBuilder();
                    if (!city.isEmpty() && !city.equals(dist)) sb.append(city);
                    if (!dist.isEmpty() && !dist.equals(city)) sb.append(sb.length() > 0 ? " · " : "").append(dist);
                    if (!road.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(road);
                    if (sb.length() > 0) out.put("place", sb.toString());
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static String wmoText(int code) {
        if (code == 0) return "晴";
        if (code == 1 || code == 2 || code == 3) return "多云";
        if (code == 45 || code == 48) return "雾";
        if (code >= 51 && code <= 57) return "毛毛雨";
        if (code >= 61 && code <= 67) return "雨";
        if (code >= 71 && code <= 77) return "雪";
        if (code >= 80 && code <= 82) return "阵雨";
        if (code == 85 || code == 86) return "阵雪";
        if (code >= 95) return "雷雨";
        return "";
    }

    /** 把环境信息写进正在进行的散步（界面拿到后再调一次确认） */
    public synchronized JSONObject applyEnv(JSONObject env) {
        if (env != null && walker.isActive()) {
            if (env.has("wx") && !env.isNull("wx")) walker.setWeather(env.optJSONObject("wx"));
            if (env.has("place")) walker.setPlace(env.optString("place", ""));
            persistSnapshot();
        }
        return stateBrief();
    }

    /** 记到某条历史记录里（详情页补天气/地点用） */
    public synchronized JSONObject applyEnvToWalk(String id, JSONObject env) {
        JSONObject w = store.findWalk(id);
        if (w != null && env != null) {
            try {
                if (env.has("wx") && !env.isNull("wx")) w.put("wx", env.optJSONObject("wx"));
                if (env.has("place")) w.put("place", env.optString("place", ""));
                store.replaceWalk(id, w);
            } catch (Exception ignored) {}
        }
        return w == null ? new JSONObject() : w;
    }

    private static String httpGet(String u, int timeoutMs) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) WalkLog/2.0");
            c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            if (c.getResponseCode() < 200 || c.getResponseCode() >= 300) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /* ---------------- 历史 ---------------- */

    public synchronized String historyJson() {
        return store.walks().toString();
    }

    public synchronized JSONObject detailJson(String id) {
        JSONObject w = store.findWalk(id);
        return w == null ? new JSONObject() : w;
    }

    public synchronized String deleteJson(String id) {
        // 顺带删掉这条记录的照片文件
        JSONObject w = store.findWalk(id);
        JSONArray ph = w == null ? null : w.optJSONArray("photos");
        if (ph != null) {
            for (int i = 0; i < ph.length(); i++) PhotoStore.delete(ctx, ph.optString(i));
        }
        store.deleteWalk(id);
        return store.walks().toString();
    }

    /** 编辑一条历史记录（日记、心情、照片列表、音乐列表） */
    public synchronized JSONObject updateWalk(String id, JSONObject patch) {
        JSONObject w = store.findWalk(id);
        if (w == null) return new JSONObject();
        try {
            if (patch != null) {
                if (patch.has("note")) w.put("note", patch.optString("note", ""));
                if (patch.has("mood")) w.put("mood", patch.optString("mood", ""));
                if (patch.has("photos")) w.put("photos", patch.optJSONArray("photos"));
                if (patch.has("music")) w.put("music", patch.optJSONArray("music"));
                if (patch.has("place")) w.put("place", patch.optString("place", ""));
                if (patch.has("start")) w.put("start", patch.optLong("start"));
            }
            store.replaceWalk(id, w);
        } catch (Exception ignored) {}
        return w;
    }

    public synchronized JSONObject profileJson() { return store.profile(); }

    public synchronized JSONObject saveProfile(JSONObject p) {
        store.setProfile(p);
        return p;
    }

    /* ---------------- 备份 / 恢复 ---------------- */

    public synchronized String exportJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("app", "walklog");
            o.put("version", 2);
            o.put("exportedAt", System.currentTimeMillis());
            o.put("profile", store.profile());
            o.put("walks", store.walks());
        } catch (Exception ignored) {}
        return o.toString();
    }

    /** 合并导入：按 id 去重，已有的不覆盖，新的插入并按开始时间倒序 */
    public synchronized JSONObject importJson(String json) {
        JSONObject r = new JSONObject();
        int added = 0, skipped = 0;
        try {
            JSONObject o = new JSONObject(json);
            JSONArray in = o.optJSONArray("walks");
            JSONArray cur = store.walks();
            java.util.HashSet<String> ids = new java.util.HashSet<>();
            for (int i = 0; i < cur.length(); i++) {
                JSONObject w = cur.optJSONObject(i);
                if (w != null) ids.add(w.optString("id", ""));
            }
            if (in != null) {
                for (int i = 0; i < in.length(); i++) {
                    JSONObject w = in.optJSONObject(i);
                    if (w == null) continue;
                    String id = w.optString("id", "");
                    if (id.isEmpty() || ids.contains(id)) { skipped++; continue; }
                    cur.put(w);
                    ids.add(id);
                    added++;
                }
            }
            // 按 start 倒序
            java.util.ArrayList<JSONObject> list = new java.util.ArrayList<>();
            for (int i = 0; i < cur.length(); i++) {
                JSONObject w = cur.optJSONObject(i);
                if (w != null) list.add(w);
            }
            java.util.Collections.sort(list, new java.util.Comparator<JSONObject>() {
                public int compare(JSONObject a, JSONObject b) {
                    return Long.compare(b.optLong("start", 0), a.optLong("start", 0));
                }
            });
            JSONArray out = new JSONArray();
            for (JSONObject w : list) out.put(w);
            store.setWalks(out);
            JSONObject p = o.optJSONObject("profile");
            if (p != null && p.optBoolean("set", false)) store.setProfile(p);
            r.put("added", added);
            r.put("skipped", skipped);
            r.put("total", out.length());
        } catch (Exception e) {
            try { r.put("error", "备份文件格式不对"); } catch (Exception ignored) {}
        }
        return r;
    }

    /** 给通知文案用的一行摘要（直接读 walker，避免每秒走一遍 binder） */
    public synchronized String notifText() {
        long now = System.currentTimeMillis();
        double km = walker.distanceM() / 1000.0;
        long steps = Math.round(walker.steps());
        long sec = Math.round(walker.durSec(now));
        long m = sec / 60, ssec = sec % 60;
        String p = walker.isPaused() ? "已暂停 · " : "散步中 · ";
        return p + (km >= 10 ? String.format(java.util.Locale.US, "%.1f", km) : String.format(java.util.Locale.US, "%.2f", km))
                + " 公里 · " + steps + " 步 · " + m + ":" + String.format(java.util.Locale.US, "%02d", ssec);
    }
}
