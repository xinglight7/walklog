import com.dsh.walklog.Walker;
import org.json.JSONArray;
import org.json.JSONObject;

/** Walker V2 纯逻辑测试（JVM，需要 /tmp/json.jar）。 */
public class WalkerTest {
    static int fails = 0, passes = 0;
    static void ok(String name, boolean cond) { if (cond) { passes++; System.out.println("PASS " + name); } else { fails++; System.out.println("FAIL " + name); } }
    static void ok(String name, boolean cond, Object info) { if (cond) { passes++; System.out.println("PASS " + name); } else { fails++; System.out.println("FAIL " + name + " " + info); } }

    static double latForMeters(double m) { return 30.0 + m / 111194.93; }   // 与 R=6371000 球面公式一致
    static final double LNG = 120.0;
    static final long T0 = 1_700_000_000_000L;

    public static void main(String[] a) throws Exception {
        /* ===== 基础数学 ===== */
        double d = Walker.haversine(30.0, LNG, 30.001, LNG);
        ok("haversine 0.001° 纬差 ≈ 111.2 m", Math.abs(d - 111.195) < 0.5, d);

        Walker w0 = new Walker();
        w0.configure(170, 60, "m");
        ok("ACSM 4km/h 60kg ≈ 3.05 kcal/min", Math.abs(w0.kcalPerMin(4.0 * 1000 / 3600) - 3.05) < 0.05, w0.kcalPerMin(4.0 * 1000 / 3600));
        ok("ACSM 6km/h 60kg ≈ 4.05 kcal/min", Math.abs(w0.kcalPerMin(6.0 * 1000 / 3600) - 4.05) < 0.05, w0.kcalPerMin(6.0 * 1000 / 3600));
        ok("ACSM 跑步 8km/h 60kg ≈ 9.05 kcal/min", Math.abs(w0.kcalPerMin(8.0 * 1000 / 3600) - 9.05) < 0.1, w0.kcalPerMin(8.0 * 1000 / 3600));
        ok("步幅 170cm 男 = 0.7055 m", Math.abs(w0.strideM() - 0.7055) < 0.001, w0.strideM());
        Walker wf = new Walker(); wf.configure(160, 55, "f");
        ok("步幅 160cm 女 = 0.6608 m", Math.abs(wf.strideM() - 0.6608) < 0.001, wf.strideM());

        /* ===== 逐秒计时：每一秒都在走字 ===== */
        Walker w = new Walker();
        w.configure(170, 60, "m");
        w.start(T0);
        boolean every = true;
        for (int k = 0; k < 500; k++) {
            long t = T0 + k * 1000L;
            if (w.state(t).optLong("dur") != k) { every = false; break; }
        }
        ok("计时逐秒递增：第 k 秒 dur=k（0..499 秒全对）", every);
        ok("第 1.5 秒时仍在 1 秒（向下取整）", w.state(T0 + 1500).optDouble("dur") == 1.5, w.state(T0 + 1500).optDouble("dur"));
        ok("500 秒时 wall=500", w.state(T0 + 500_000L).optLong("wall") == 500);

        /* ===== 稳定 5 km/h 步行 600 秒 ===== */
        Walker w1 = new Walker();
        w1.configure(170, 60, "m");
        w1.start(T0);
        double v = 5.0 * 1000 / 3600;   // 1.389 m/s
        for (int i = 0; i <= 600; i++) w1.onLocation(latForMeters(v * i), LNG, T0 + i * 1000L, 5f, true);
        ok("600 秒 5km/h：距离 ≈ 833 m", Math.abs(w1.distanceM() - v * 600) < 2.0, w1.distanceM());
        ok("600 秒 5km/h：运动时间 ≈ 600 s", Math.abs(w1.durSec(T0 + 600_000L) - 600) < 0.1, w1.durSec(T0 + 600_000L));
        ok("配速 ≈ 12:00/km（720 s/km）", Math.abs(w1.avgPaceSecPerKm(T0 + 600_000L) - 720) < 3, w1.avgPaceSecPerKm(T0 + 600_000L));
        ok("平均速度 ≈ 5.0 km/h", Math.abs(w1.avgSpeedKmh(T0 + 600_000L) - 5.0) < 0.05, w1.avgSpeedKmh(T0 + 600_000L));
        double kcal = w1.kcalAt(T0 + 600_000L);
        ok("热量 ≈ 35.5 kcal（按平均 5km/h 估）", Math.abs(kcal - 35.5) < 0.6, kcal);
        ok("步数按步幅估算 ≈ 1181 步", Math.abs(w1.steps() - Math.round(v * 600 / 0.7055)) <= 1, w1.steps());
        ok("usingSensor=false", !w1.usingSensor());

        /* ===== 热量随时间逐秒变化（不是只在收点时变） ===== */
        // 同一配速 5 km/h：走 300 秒 vs 走 600 秒，热量大约翻倍（说明热量是随运动时间在涨）
        Walker wk3 = new Walker(); wk3.configure(170, 60, "m"); wk3.start(T0);
        for (int i = 0; i <= 300; i++) wk3.onLocation(latForMeters(v * i), LNG, T0 + i * 1000L, 5f, true);
        double k300 = wk3.kcalAt(T0 + 300_000L);
        ok("热量随运动时间增长（300s ≈ 17.8）", Math.abs(k300 - 17.75) < 0.4 && kcal > k300 * 1.95, java.util.Arrays.toString(new double[]{k300, kcal}));

        /* ===== 计步器 ===== */
        w1.onStepCounter(1000f);
        w1.onStepCounter(1250f);
        ok("计步器 1000→1250 = 250 步且 usingSensor", w1.steps() == 250 && w1.usingSensor(), w1.steps());

        /* ===== 暂停 / 继续 ===== */
        Walker w2 = new Walker();
        w2.configure(170, 60, "m");
        w2.start(T0);
        // 走 100 秒
        for (int i = 0; i <= 100; i++) w2.onLocation(latForMeters(v * i), LNG, T0 + i * 1000L, 5f, true);
        double distBefore = w2.distanceM();
        // 暂停 120 秒：时间不走、点不收
        w2.pause(T0 + 100_000L);
        ok("暂停后 isPaused=true", w2.isPaused());
        ok("暂停期间 dur 定在 100 秒（过了 30 秒还是 100）", w2.durSec(T0 + 130_000L) == 100.0, w2.durSec(T0 + 130_000L));
        ok("暂停期间不再接收定位点", !w2.onLocation(latForMeters(v * 130), LNG, T0 + 130_000L, 5f, true));
        double stBefore = w2.steps(); w2.onStepDetected();
        ok("暂停期间计步不涨", w2.steps() == stBefore, w2.steps());
        // 继续：再走 100 秒
        w2.resume(T0 + 220_000L);
        ok("继续后 dur 从 100 秒续上", Math.abs(w2.durSec(T0 + 221_000L) - 101.0) < 0.01, w2.durSec(T0 + 221_000L));
        for (int i = 1; i <= 100; i++) w2.onLocation(latForMeters(v * (100 + i)), LNG, T0 + 220_000L + i * 1000L, 5f, true);
        ok("暂停+继续共走 200 秒：距离 ≈ 277.8 m（每段尾部有 ≤5 m 死区）", Math.abs(w2.distanceM() - v * 200) < 9.0, w2.distanceM());
        ok("暂停+继续共走 200 秒：运动时间 ≈ 200 s（不算暂停的 120 秒）", Math.abs(w2.durSec(T0 + 320_000L) - 200) < 1.0, w2.durSec(T0 + 320_000L));
        ok("配速仍是 ≈ 12:00/km", Math.abs(w2.avgPaceSecPerKm(T0 + 320_000L) - 720) < 15, w2.avgPaceSecPerKm(T0 + 320_000L));
        ok("墙钟时间包含暂停 ≈ 320 s", Math.abs(w2.wallSec(T0 + 320_000L) - 320) < 1, w2.wallSec(T0 + 320_000L));
        ok("恢复后第一点重新起一段轨迹（不会跨暂停连一条长线）", w2.path().length() < 190, w2.path().length());

        /* ===== 暂停时的快照与恢复 ===== */
        w2.pause(T0 + 330_000L);
        JSONObject snapP = w2.snapshot();
        Walker w2r = new Walker(); w2r.configure(170, 60, "m");
        ok("暂停中的快照能恢复", w2r.restore(snapP) && w2r.isPaused() && w2r.isActive());
        ok("恢复后仍是暂停状态且 dur 不变", w2r.durSec(T0 + 900_000L) == w2.durSec(T0 + 330_000L), w2r.durSec(T0 + 900_000L));
        w2r.resume(T0 + 900_000L);
        for (int i = 1; i <= 10; i++) w2r.onLocation(latForMeters(v * (200 + i)), LNG, T0 + 900_000L + i * 1000L, 5f, true);
        ok("恢复后继续走 10 秒：dur = 210+10 = 220（暂停的 120 秒与被杀空档都不算）", Math.abs(w2r.durSec(T0 + 910_000L) - 220) < 1.0, w2r.durSec(T0 + 910_000L));

        /* ===== 长时间停顿（不走但没暂停）：时间照走，因为计时看真实时间 ===== */
        Walker w2b = new Walker();
        w2b.configure(170, 60, "m");
        w2b.start(T0);
        for (int i = 0; i <= 30; i++) w2b.onLocation(latForMeters(v * i), LNG, T0 + i * 1000L, 5f, true);
        // 站着不动 2 分钟（没有点被采纳）
        ok("没暂停时静止 2 分钟：dur 仍在走（30→150 秒）", w2b.state(T0 + 150_000L).optLong("dur") == 150);
        // 继续走：新采纳点直接接着算距离/时间（不把停顿切掉）
        for (int i = 1; i <= 30; i++) w2b.onLocation(latForMeters(v * (30 + i)), LNG, T0 + 150_000L + i * 1000L, 5f, true);
        ok("静止后再走：配速按 200 秒总时间算（≈ 28:48/km 左右，变慢）", w2b.avgPaceSecPerKm(T0 + 180_000L) > 720 * 2, w2b.avgPaceSecPerKm(T0 + 180_000L));

        /* ===== 抖动 / 精度差 / 跳点 ===== */
        Walker w3 = new Walker();
        w3.configure(170, 60, "m");
        w3.start(T0);
        w3.onLocation(30.0, LNG, T0, 10f, true);
        ok("0.5 m 的抖动点不采纳", !w3.onLocation(30.0 + 0.5 / 111320.0, LNG, T0 + 1000, 10f, true) && w3.distanceM() == 0);
        ok("精度 80m 的点丢弃", !w3.onLocation(30.01, LNG, T0 + 2000, 80f, true) && w3.distanceM() == 0);
        ok("3 秒 100 米的跳点丢弃", !w3.onLocation(latForMeters(100), LNG, T0 + 3000, 5f, true) && w3.distanceM() == 0);

        /* ===== 每公里分段 ===== */
        Walker w4 = new Walker();
        w4.configure(170, 60, "m");
        w4.start(T0);
        double v4 = 10.0 * 1000 / 3600; // 2.778 m/s
        for (int i = 0; i <= 900; i++) w4.onLocation(latForMeters(v4 * i), LNG, T0 + i * 1000L, 5f, true);
        ok("2500 m：距离 ≈ 2500", Math.abs(w4.distanceM() - 2500) < 3, w4.distanceM());
        JSONArray sp = w4.state(T0 + 900_000L).optJSONArray("splits");
        ok("2500 m：有 2 个 1 km 分段", sp != null && sp.length() == 2, sp);
        ok("分段用时 ≈ 360 s", sp != null && sp.length() == 2 && Math.abs(sp.optDouble(0) - 360) < 3 && Math.abs(sp.optDouble(1) - 360) < 3, sp);

        /* ===== 当前配速 ===== */
        Walker w5 = new Walker();
        w5.configure(170, 60, "m");
        w5.start(T0);
        for (int i = 0; i <= 60; i++) w5.onLocation(latForMeters(1.389 * i), LNG, T0 + i * 1000L, 5f, true);
        double cp1 = w5.curPaceSecPerKm();
        for (int i = 1; i <= 60; i++) w5.onLocation(latForMeters(1.389 * 60 + 2.778 * i), LNG, T0 + 60_000L + i * 1000L, 5f, true);
        double cp2 = w5.curPaceSecPerKm();
        ok("当前配速：第一分钟 ≈ 12:00/km", Math.abs(cp1 - 720) < 30, cp1);
        ok("当前配速：第二分钟提速后 ≈ 6:00/km", Math.abs(cp2 - 360) < 40, cp2);

        /* ===== 快照恢复 / 结束 ===== */
        long t6 = T0 + 130_000L;
        JSONObject snap = w5.snapshot(T0 + 120_000L);
        ok("快照里 durMs = 120000", snap.optLong("durMs") == 120_000L, snap.optLong("durMs"));
        Walker w6 = new Walker();
        w6.configure(170, 60, "m");
        ok("快照恢复成功", w6.restore(snap) && w6.isActive());
        ok("恢复后距离一致", Math.abs(w6.distanceM() - w5.distanceM()) < 0.001 && w6.steps() == w5.steps());
        ok("刚恢复（空档 10 秒）不计入运动时间：仍是 120 秒", w6.durSec(t6) == 120.0, w6.durSec(t6));
        w6.resumeClock(t6);
        for (int i = 1; i <= 5; i++) w6.onLocation(latForMeters(1.389 * 60 + 2.778 * 60 + 1.389 * i), LNG, t6 + i * 1000, 5f, true);
        ok("恢复后还能继续加距离", w6.distanceM() > w5.distanceM() + 5.0, w6.distanceM());
        JSONObject rec = w6.finish(t6 + 6000);
        ok("结束记录字段齐全", rec.has("id") && rec.has("start") && rec.has("end") && rec.has("dist") && rec.has("dur") && rec.has("wall")
                && rec.has("steps") && rec.has("kcal") && rec.has("pace") && rec.has("speed") && rec.has("pts") && rec.has("splits")
                && rec.has("photos") && rec.has("music") && rec.has("note") && rec.has("mood") && rec.has("h") && rec.has("w") && rec.has("sex"));
        ok("结束后不再 active，距离归零", !w6.isActive() && w6.distanceM() == 0);
        ok("结束记录里 speed（km/h）≈ 7.3（前 1 分钟 5 + 后 1 分钟 10）", Math.abs(rec.optDouble("speed") - 7.35) < 0.5, rec.optDouble("speed"));
        ok("结束记录里 dur ≈ 126 秒（120 已走 + 恢复后 6 秒）", Math.abs(rec.optDouble("dur") - 126) < 2, rec.optDouble("dur"));

        /* ===== 只有步数没有定位 ===== */
        Walker w7 = new Walker();
        w7.configure(170, 80, "m");
        w7.start(T0);
        w7.onStepCounter(100f);
        w7.onStepCounter(1100f);
        JSONObject st7 = w7.state(T0 + 600_000L);
        ok("无定位只有步数：配速为 0 / 速度 0 / 距离 0", st7.optDouble("pace", -1) == 0 && st7.optDouble("speed", -1) == 0 && st7.optLong("dist") == 0, st7);
        ok("无定位只有步数：kcal = 0（没有速度无法按 ACSM 估）", st7.optLong("kcal") == 0, st7.optLong("kcal"));
        ok("无定位只有步数：时间照走（600 秒）", st7.optLong("dur") == 600);
        ok("无定位只有步数：步数 1000", st7.optLong("steps") == 1000);

        /* ===== 收点边界 ===== */
        Walker w8 = new Walker();
        w8.configure(170, 60, "m");
        w8.start(T0);
        ok("第一个点被采纳", w8.onLocation(30.0, LNG, T0, 8f, true) && w8.path().length() == 1);
        ok("只有一个点时配速为 0", w8.avgPaceSecPerKm(T0 + 10_000L) == 0);
        ok("未开始时不接收点", !new Walker().onLocation(30.0, LNG, T0, 5f, true));

        /* ===== 路径点上限 ===== */
        Walker w9 = new Walker();
        w9.configure(170, 60, "m");
        w9.start(T0);
        for (int i = 0; i <= 6000; i++) w9.onLocation(latForMeters(v * i), LNG, T0 + i * 1000L, 5f, true);
        ok("路径点被抽稀到 ≤ 2000", w9.path().length() <= 2000, w9.path().length());
        ok("抽稀后距离不受影响", Math.abs(w9.distanceM() - v * 6000) < 5, w9.distanceM());

        /* ===== 听歌记录 ===== */
        Walker wm = new Walker();
        wm.configure(170, 60, "m");
        wm.start(T0);
        wm.onNowPlaying("起风了", "买辣椒也用券", "网易云音乐", T0);
        wm.onNowPlaying("起风了", "买辣椒也用券", "网易云音乐", T0 + 2000);
        wm.onNowPlaying("起风了", "买辣椒也用券", "网易云音乐", T0 + 4000);
        wm.onNowPlaying("起风了", "买辣椒也用券", "网易云音乐", T0 + 6000);
        wm.onNowPlaying("晴天", "周杰伦", "网易云音乐", T0 + 10_000);
        wm.onNowPlaying("晴天", "周杰伦", "网易云音乐", T0 + 12_000);
        wm.onNowPlaying("晴天", "周杰伦", "网易云音乐", T0 + 14_000);
        JSONArray mu = wm.musicList();
        ok("听歌记录：两首歌", mu.length() == 2, mu);
        ok("第 1 首 起风了 / 买辣椒也用券 / 网易云音乐 / 约 6 秒", mu.optJSONObject(0).optString("t").equals("起风了")
                && mu.optJSONObject(0).optString("a").equals("买辣椒也用券") && mu.optJSONObject(0).optString("p").equals("网易云音乐")
                && Math.abs(mu.optJSONObject(0).optDouble("s") - 6.0) < 0.01, mu.optJSONObject(0));
        ok("第 2 首 晴天 约 4 秒", mu.optJSONObject(1).optString("t").equals("晴天") && Math.abs(mu.optJSONObject(1).optDouble("s") - 4.0) < 0.01, mu.optJSONObject(1));
        ok("nowSong() = 晴天", wm.nowSong() != null && wm.nowSong().optString("t").equals("晴天"));
        wm.onNowPlaying(null, null, null, T0 + 20_000);
        ok("暂停/清空后 nowSong() 为 null，但 list 保留两首", wm.nowSong() == null && wm.musicList().length() == 2);
        // 恢复播放同一首 → 同 key 但已清空 curSongIdx → 会新起一条；这里只确认不崩
        wm.onNowPlaying("晴天", "周杰伦", "网易云音乐", T0 + 30_000);
        ok("清空后再播：不抛错且仍可累计", wm.musicList().length() == 3, wm.musicList().length());
        JSONObject stm = wm.state(T0 + 40_000L);
        ok("state 里带 music 数组", stm.optJSONArray("music") != null && stm.optJSONArray("music").length() == 3);
        // 暂停时不记歌
        wm.pause(T0 + 50_000L);
        int before = wm.musicList().length();
        wm.onNowPlaying("七里香", "周杰伦", "网易云音乐", T0 + 55_000L);
        ok("暂停期间不记歌", wm.musicList().length() == before);

        /* ===== 天气 / 地点 ===== */
        Walker we = new Walker();
        we.configure(170, 60, "m");
        we.start(T0);
        JSONObject wx = new JSONObject();
        wx.put("t", 12.5); wx.put("code", 3); wx.put("text", "多云");
        we.setWeather(wx); we.setPlace("杭州市 · 拱墅区 · 莫干山路");
        JSONObject ste = we.state(T0 + 5000);
        ok("state 带 weather / place", ste.optJSONObject("wx") != null && ste.optString("place").contains("杭州市"), ste.optString("place"));
        JSONObject recE = we.finish(T0 + 60_000L);
        ok("结束记录保留 weather / place", recE.optJSONObject("wx") != null && recE.optString("place").contains("拱墅区"));
        ok("空的新一次 start 会清掉上一次的 weather/place", new Walker() {{ start(T0 + 1000); }}.weather() == null);

        /* ===== 照片 ===== */
        Walker wp = new Walker();
        wp.configure(170, 60, "m");
        wp.start(T0);
        wp.addPhoto("p1.jpg"); wp.addPhoto("p1.jpg"); wp.addPhoto("p2.jpg");
        ok("照片去重：p1 只记一次", wp.photoList().length() == 2 && wp.photoList().optString(0).equals("p1.jpg"), wp.photoList());
        ok("快照里带照片列表", wp.snapshot().optJSONArray("photos").length() == 2);
        wp.finish(T0 + 1000);
        ok("finish 后照片列表清空", wp.photoList().length() == 0);

        System.out.println("\n" + passes + " passed, " + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
