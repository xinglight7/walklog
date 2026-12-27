package com.dsh.walklog;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 一次散步的实时记录核心（纯逻辑，方便单测）。
 *
 * 计时：从开始到结束，减去「暂停」的时间，按真实时钟走（每秒都在走字）；
 * 距离：球面公式；两次采纳点之间移动不足「定位精度（封顶 15 米）」当作抖动；
 * 配速 / 速度：距离 ÷ 运动时间；
 * 热量：ACSM 步行公式（> 6.4 km/h 用跑步公式），随运动时间与当前平均速度实时估算；
 * 每公里配速：按距离插值算出每个整公里的用时。
 */
public class Walker {
    public static final double MIN_SEG = 1.5;     // 小于这个距离当作定位抖动
    public static final double MAX_SPEED = 8.0;   // 大于 8 m/s（28.8 km/h）当作跳点
    public static final double MAX_ACC = 50.0;    // 精度差于 50 米的点直接丢
    public static final int MAX_POINTS = 2000;

    private boolean active = false, paused = false;
    private String id = "";
    private long startMs = 0, runMs = 0, resumedAt = 0, lastMs = 0;
    private double distM = 0;
    private double steps = 0, stepFrozen = 0;
    private boolean stepSensor = false;
    private Double stepBase = null, lastStepVal = null;
    private JSONArray points = new JSONArray();
    private JSONArray splits = new JSONArray();
    private boolean hasLast = false;
    private double lastLat = 0, lastLng = 0, lastAcc = 0, lastT = 0;
    private double height = 170, weight = 60;
    private String sex = "m";
    private JSONArray photos = new JSONArray();
    private JSONArray music = new JSONArray();
    private String curSongKey = "";
    private int curSongIdx = -1;
    private long curSongAt = 0;
    private JSONObject wx = null;
    private String place = "";

    public boolean isActive() { return active; }
    public boolean isPaused() { return paused; }

    public synchronized void configure(double h, double w, String s) {
        if (h >= 80 && h <= 250) height = h;
        if (w >= 20 && w <= 300) weight = w;
        if ("m".equals(s) || "f".equals(s)) sex = s;
    }

    public double strideM() {
        // 步幅 ≈ 身高 × 系数（男 0.415，女 0.413）
        return height * ("f".equals(sex) ? 0.413 : 0.415) / 100.0;
    }

    /* ---------------- 生命周期 ---------------- */

    public synchronized void start(long nowMs) {
        active = true;
        paused = false;
        id = "w" + nowMs;
        startMs = nowMs;
        runMs = 0;
        resumedAt = nowMs;
        lastMs = nowMs;
        distM = 0;
        steps = 0; stepFrozen = 0; stepSensor = false; stepBase = null; lastStepVal = null;
        points = new JSONArray();
        splits = new JSONArray();
        hasLast = false;
        photos = new JSONArray();
        music = new JSONArray();
        curSongKey = ""; curSongIdx = -1; curSongAt = nowMs;
        wx = null;
        place = "";
    }

    public synchronized void pause(long nowMs) {
        if (!active || paused) return;
        runMs += Math.max(0, nowMs - resumedAt);
        paused = true;
        lastMs = nowMs;
        hasLast = false;              // 暂停期间 GPS 关闭，恢复后重新起一段轨迹，不跨暂停连线
        stepFrozen = steps;
        stepBase = null;
        curSongAt = nowMs;
    }

    public synchronized void resume(long nowMs) {
        if (!active || !paused) return;
        paused = false;
        resumedAt = nowMs;
        lastMs = nowMs;
        curSongAt = nowMs;
    }

    public synchronized long runMsAt(long nowMs) {
        return paused ? runMs : runMs + Math.max(0, nowMs - resumedAt);
    }
    public synchronized double durSec(long nowMs) { return runMsAt(nowMs) / 1000.0; }
    public synchronized double wallSec(long nowMs) {
        return startMs <= 0 ? 0 : Math.max(0, (nowMs - startMs) / 1000.0);
    }

    /* ---------------- 定位 ---------------- */

    /** 收到一个定位点。返回 true 表示这个点被采纳进了轨迹。 */
    public synchronized boolean onLocation(double lat, double lng, long timeMs, float acc, boolean hasAcc) {
        if (!active || paused) return false;
        if (timeMs <= 0) timeMs = System.currentTimeMillis();
        if (timeMs < startMs) return false;
        if (hasAcc && acc > MAX_ACC) return false;

        if (!hasLast) {
            hasLast = true;
            lastLat = lat; lastLng = lng; lastAcc = acc; lastT = (double) timeMs;
            points.put(pt(lat, lng, timeMs, acc));
            if (timeMs > lastMs) lastMs = timeMs;
            return true;
        }

        double dt = (timeMs - lastT) / 1000.0;
        if (dt <= 0.2) return false;
        double d = haversine(lastLat, lastLng, lat, lng);
        // 死区：从「上一个采纳的点」量起，累积移动超过阈值才采纳，
        // 阈值取定位精度（封顶 15 米），这样原地抖动不会被算进去，时间和距离也不丢。
        double segMin = Math.max(MIN_SEG, Math.min(15.0, Math.max(acc, lastAcc)));
        if (d < segMin) return false;
        double speed = d / dt;
        if (speed > MAX_SPEED) return false;

        double nowDur = durSec(timeMs);
        double prevDur = nowDur - dt;      // 上一个采纳点那一刻的累计运动秒
        distM += d;

        // 每满 1 km 记一个「这一公里的配速」（在两点之间线性插值）
        int doneKm = splits.length();
        int nowKm = (int) Math.floor(distM / 1000.0);
        while (doneKm < nowKm) {
            double kmPoint = (doneKm + 1) * 1000.0;
            double frac = (kmPoint - (distM - d)) / d;
            double prevCum = 0;
            for (int k = 0; k < splits.length(); k++) prevCum += splits.optDouble(k, 0);
            double boundary = prevDur + frac * (nowDur - prevDur);
            try { splits.put(Math.round((boundary - prevCum) * 10.0) / 10.0); } catch (Exception ignored) {}
            doneKm++;
        }

        lastLat = lat; lastLng = lng; lastAcc = acc; lastT = (double) timeMs;
        if (timeMs > lastMs) lastMs = timeMs;
        points.put(pt(lat, lng, timeMs, acc));
        thinIfNeeded();
        return true;
    }

    public static double haversine(double lat1, double lng1, double lat2, double lng2) {
        double R = 6371000.0;
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = p2 - p1, dl = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2)
                + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * R * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    /* ---------------- 计步 ---------------- */

    /** 计步传感器读数（开机以来的累计步数） */
    public synchronized void onStepCounter(float totalSinceBoot) {
        if (!active || paused) return;
        if (stepBase == null) {
            stepBase = (double) totalSinceBoot;
            stepSensor = true;
        }
        lastStepVal = (double) totalSinceBoot;
        double s = lastStepVal - stepBase;
        if (s >= 0) steps = stepFrozen + s;
    }

    /** 没有计步器、只有「每走一步触发一次」的传感器时：逐次累加 */
    public synchronized void onStepDetected() {
        if (!active || paused) return;
        stepSensor = true;
        steps += 1;
    }

    public synchronized double steps() {
        return stepSensor ? steps : Math.round(distM / strideM());
    }
    public synchronized boolean usingSensor() { return stepSensor; }

    /* ---------------- 听歌 ---------------- */

    /** 当前正在播放的歌（null 表示没有在播 / 没开通知使用权） */
    public synchronized void onNowPlaying(String title, String artist, String app, long nowMs) {
        if (!active || paused) return;
        if (title == null || title.isEmpty()) {
            curSongKey = ""; curSongIdx = -1; curSongAt = nowMs;
            return;
        }
        String ar = artist == null ? "" : artist;
        String pk = app == null ? "" : app;
        String key = pk + "|" + title + "|" + ar;
        if (!key.equals(curSongKey)) {
            curSongKey = key;
            curSongAt = nowMs;
            try {
                JSONObject o = new JSONObject();
                o.put("t", title);
                o.put("a", ar);
                o.put("p", pk);
                o.put("s", 0);
                music.put(o);
                curSongIdx = music.length() - 1;
            } catch (Exception ignored) { curSongIdx = -1; }
        } else {
            long dt = nowMs - curSongAt;
            curSongAt = nowMs;
            if (dt > 0 && dt <= 5000 && curSongIdx >= 0) {
                JSONObject o = music.optJSONObject(curSongIdx);
                if (o != null) {
                    try { o.put("s", Math.round(o.optDouble("s", 0) + dt / 1000.0)); } catch (Exception ignored) {}
                }
            }
        }
    }

    public synchronized JSONObject nowSong() {
        if (curSongKey.isEmpty() || curSongIdx < 0 || curSongIdx >= music.length()) return null;
        JSONObject o = music.optJSONObject(curSongIdx);
        if (o == null) return null;
        try {
            JSONObject r = new JSONObject();
            r.put("t", o.optString("t", ""));
            r.put("a", o.optString("a", ""));
            return r;
        } catch (Exception e) { return null; }
    }

    public synchronized JSONArray musicList() { return music; }
    public synchronized JSONArray photoList() { return photos; }

    public synchronized void addPhoto(String name) {
        if (name == null || name.isEmpty()) return;
        for (int i = 0; i < photos.length(); i++) if (name.equals(photos.optString(i))) return;
        photos.put(name);
    }

    /* ---------------- 天气 / 地点 ---------------- */

    public synchronized void setWeather(JSONObject w) { wx = w; }
    public synchronized JSONObject weather() { return wx; }
    public synchronized void setPlace(String p) { place = p == null ? "" : p; }
    public synchronized String place() { return place == null ? "" : place; }

    /** 最后一个被采纳的定位点，没有返回 null */
    public synchronized double[] lastCoord() {
        if (!hasLast) return null;
        return new double[]{lastLat, lastLng};
    }

    /* ---------------- 热量 / 配速 / 速度 ---------------- */

    /** ACSM：步行 VO2 = 3.5 + 0.1×v(m/min)；跑步（>6.4 km/h）VO2 = 3.5 + 0.2×v；kcal/min = VO2×体重/1000×5 */
    public static double kcalPerMinFor(double speedMps, double weightKg) {
        double v = Math.max(0, speedMps * 60.0);
        double vo2 = v > 6.4 * 1000.0 / 60.0 ? 3.5 + 0.2 * v : 3.5 + 0.1 * v;
        return vo2 * weightKg / 1000.0 * 5.0;
    }

    public double kcalPerMin(double speedMps) {
        return kcalPerMinFor(speedMps, weight);
    }

    /** 按「整次平均速度」实时估算的累计热量（kcal） */
    public synchronized double kcalAt(long nowMs) {
        double dur = durSec(nowMs);
        if (dur <= 0 || distM < 0.5) return 0;
        double avgSpeed = distM / dur;
        return kcalPerMin(avgSpeed) * dur / 60.0;
    }

    public synchronized double avgSpeedKmh(long nowMs) {
        double dur = durSec(nowMs);
        if (dur <= 0) return 0;
        return (distM / 1000.0) / (dur / 3600.0);
    }

    /** 平均配速（秒/公里）；距离太短返回 0 */
    public synchronized double avgPaceSecPerKm(long nowMs) {
        double dur = durSec(nowMs);
        if (distM < 20 || dur <= 0) return 0;
        return dur / (distM / 1000.0);
    }

    /** 当前（最近一段）配速：取最近 60 秒内移动的距离 */
    public synchronized double curPaceSecPerKm() {
        int n = points.length();
        if (n < 2) return 0;
        JSONObject last = points.optJSONObject(n - 1);
        double tEnd = last == null ? 0 : last.optDouble("t", 0);
        if (tEnd <= 0) return 0;
        double d = 0;
        double t0 = -1;
        for (int i = n - 1; i >= 0; i--) {
            JSONObject p = points.optJSONObject(i);
            if (p == null) continue;
            if (t0 < 0) t0 = p.optDouble("t", 0);
            if (tEnd - p.optDouble("t", 0) > 60) break;
            if (i > 0) {
                JSONObject q = points.optJSONObject(i - 1);
                if (q != null) d += haversine(q.optDouble("la"), q.optDouble("ln"), p.optDouble("la"), p.optDouble("ln"));
            }
            t0 = p.optDouble("t", 0);
        }
        double dt = tEnd - t0;
        if (dt < 5 || d < 3) return 0;
        return dt / (d / 1000.0);
    }

    /* ---------------- 快照 / 状态 / 结束 ---------------- */

    private void thinIfNeeded() {
        if (points.length() <= MAX_POINTS) return;
        JSONArray n = new JSONArray();
        for (int i = 0; i < points.length(); i += 2) n.put(points.opt(i));
        points = n;
    }

    private JSONObject pt(double lat, double lng, long timeMs, float acc) {
        JSONObject o = new JSONObject();
        try {
            o.put("la", round6(lat));
            o.put("ln", round6(lng));
            o.put("t", Math.round((timeMs - startMs) / 100.0) / 10.0);
            o.put("a", Math.round(acc));
        } catch (Exception ignored) {}
        return o;
    }

    private static double round6(double v) { return Math.round(v * 1e6) / 1e6; }
    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }

    public synchronized JSONObject state(long nowMs) { return state(nowMs, true); }

    /** withPath=false 时不带轨迹点（轮询用，省流量省电） */
    public synchronized JSONObject state(long nowMs, boolean withPath) {
        JSONObject o = new JSONObject();
        try {
            o.put("active", active);
            o.put("paused", paused);
            o.put("id", id);
            o.put("start", startMs);
            o.put("dist", round1(distM));
            o.put("dur", round1(durSec(nowMs)));
            o.put("wall", round1(wallSec(nowMs)));
            o.put("steps", Math.round(steps()));
            o.put("sensor", stepSensor);
            o.put("kcal", Math.round(kcalAt(nowMs)));
            o.put("pace", Math.round(avgPaceSecPerKm(nowMs) * 10.0) / 10.0);
            o.put("curPace", Math.round(curPaceSecPerKm() * 10.0) / 10.0);
            o.put("speed", Math.round(avgSpeedKmh(nowMs) * 10.0) / 10.0);
            o.put("photos", photos);
            o.put("music", music);
            JSONObject ns = nowSong();
            if (ns != null) o.put("nowSong", ns);
            if (wx != null) o.put("wx", wx);
            o.put("place", place == null ? "" : place);
            if (withPath) {
                o.put("pts", points);
                o.put("splits", splits);
            }
        } catch (Exception ignored) {}
        return o;
    }

    /** 结束：返回可存进历史的完整记录，并把当前状态清空 */
    public synchronized JSONObject finish(long nowMs) {
        JSONObject rec = new JSONObject();
        try {
            rec.put("id", id);
            rec.put("start", startMs);
            rec.put("end", nowMs);
            rec.put("dist", round1(distM));
            rec.put("dur", round1(durSec(nowMs)));
            rec.put("wall", round1((Math.max(nowMs, lastMs) - startMs) / 1000.0));
            rec.put("steps", Math.round(steps()));
            rec.put("sensor", stepSensor);
            rec.put("kcal", Math.round(kcalAt(nowMs)));
            rec.put("pace", Math.round(avgPaceSecPerKm(nowMs) * 10.0) / 10.0);
            rec.put("speed", Math.round(avgSpeedKmh(nowMs) * 10.0) / 10.0);
            rec.put("pts", points);
            rec.put("splits", splits);
            rec.put("photos", photos);
            rec.put("music", music);
            rec.put("mood", "");
            rec.put("note", "");
            rec.put("h", height);
            rec.put("w", weight);
            rec.put("sex", sex);
            if (wx != null) rec.put("wx", wx);
            rec.put("place", place == null ? "" : place);
        } catch (Exception ignored) {}

        active = false;
        paused = false;
        runMs = 0; distM = 0; steps = 0; stepFrozen = 0;
        stepSensor = false; stepBase = null; lastStepVal = null;
        points = new JSONArray(); splits = new JSONArray();
        hasLast = false;
        photos = new JSONArray(); music = new JSONArray();
        curSongKey = ""; curSongIdx = -1;
        wx = null; place = "";
        return rec;
    }

    public synchronized JSONObject snapshot() { return snapshot(System.currentTimeMillis()); }

    /** 在时刻 nowMs 拍快照（durMs = 此刻累计运动毫秒，进程被杀后按它恢复，不把空档算进去） */
    public synchronized JSONObject snapshot(long nowMs) {
        JSONObject o = new JSONObject();
        try {
            o.put("active", active);
            o.put("paused", paused);
            o.put("id", id);
            o.put("start", startMs);
            o.put("runMs", runMs);
            o.put("durMs", runMsAt(nowMs));
            o.put("savedAt", nowMs);
            o.put("last", lastMs);
            o.put("dist", distM);
            o.put("steps", steps);
            o.put("stepFrozen", stepFrozen);
            o.put("sensor", stepSensor);
            if (stepBase != null) o.put("stepBase", stepBase);
            if (lastStepVal != null) o.put("stepLast", lastStepVal);
            if (hasLast) {
                o.put("lastLa", lastLat);
                o.put("lastLn", lastLng);
                o.put("lastAcc", lastAcc);
                o.put("lastT", lastT);
            }
            o.put("pts", points);
            o.put("splits", splits);
            o.put("photos", photos);
            o.put("music", music);
            o.put("curSongKey", curSongKey);
            o.put("curSongIdx", curSongIdx);
            o.put("curSongAt", curSongAt);
            if (wx != null) o.put("wx", wx);
            o.put("place", place == null ? "" : place);
            o.put("h", height);
            o.put("w", weight);
            o.put("sex", sex);
        } catch (Exception ignored) {}
        return o;
    }

    /** 从持久化的快照里恢复（进程被杀后接着记）。兼容 V1 快照。 */
    public synchronized boolean restore(JSONObject snap) {
        if (snap == null || !snap.optBoolean("active", false)) return false;
        try {
            active = true;
            paused = snap.optBoolean("paused", false);
            id = snap.optString("id", "");
            startMs = snap.optLong("start", System.currentTimeMillis());
            lastMs = snap.optLong("last", startMs);
            long nowR = System.currentTimeMillis();
            if (snap.has("durMs")) {
                // V2 快照：直接恢复当时已经累计的运动毫秒；被杀掉到重新打开之间的空档不算
                runMs = snap.optLong("durMs", 0);
                resumedAt = paused ? snap.optLong("last", nowR) : nowR;
            } else if (snap.has("runMs")) {
                runMs = snap.optLong("runMs", 0);
                resumedAt = paused ? snap.optLong("last", nowR) : nowR;
            } else {
                // V1 快照：只有 moving（秒）
                runMs = Math.round(snap.optDouble("moving", 0) * 1000.0);
                resumedAt = nowR;
            }
            distM = snap.optDouble("dist", 0);
            steps = snap.optDouble("steps", 0);
            stepFrozen = snap.optDouble("stepFrozen", 0);
            stepSensor = snap.optBoolean("sensor", false);
            stepBase = snap.has("stepBase") ? snap.optDouble("stepBase") : null;
            lastStepVal = snap.has("stepLast") ? snap.optDouble("stepLast") : null;
            points = snap.optJSONArray("pts") != null ? snap.optJSONArray("pts") : new JSONArray();
            splits = snap.optJSONArray("splits") != null ? snap.optJSONArray("splits") : new JSONArray();
            photos = snap.optJSONArray("photos") != null ? snap.optJSONArray("photos") : new JSONArray();
            music = snap.optJSONArray("music") != null ? snap.optJSONArray("music") : new JSONArray();
            curSongKey = snap.optString("curSongKey", "");
            curSongIdx = snap.optInt("curSongIdx", -1);
            curSongAt = snap.optLong("curSongAt", System.currentTimeMillis());
            wx = snap.optJSONObject("wx");
            place = snap.optString("place", "");
            if (snap.has("h")) height = snap.optDouble("h", height);
            if (snap.has("w")) weight = snap.optDouble("w", weight);
            if (snap.has("sex")) sex = snap.optString("sex", sex);
            if (snap.has("lastLa")) {
                hasLast = true;
                lastLat = snap.optDouble("lastLa");
                lastLng = snap.optDouble("lastLn");
                lastAcc = snap.optDouble("lastAcc", 0);
                lastT = snap.optDouble("lastT", startMs);
            } else if (points.length() > 0) {
                JSONObject p = points.optJSONObject(points.length() - 1);
                if (p != null) {
                    hasLast = true;
                    lastLat = p.optDouble("la"); lastLng = p.optDouble("ln");
                    lastAcc = p.optDouble("a", 0);
                    lastT = startMs + p.optDouble("t", 0) * 1000.0;
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 从快照恢复后，把"最后活动时间"拉到当前，避免把被杀掉到重新打开之间的空档算进运动时间 */
    public synchronized void resumeClock(long nowMs) {
        resumedAt = nowMs;
        lastMs = nowMs;
        curSongAt = nowMs;
    }

    public synchronized String id() { return id; }
    public synchronized long startMs() { return startMs; }
    public synchronized double distanceM() { return distM; }
    public synchronized double movingSec() { return runMs / 1000.0; }
    public synchronized JSONArray path() { return points; }
}
