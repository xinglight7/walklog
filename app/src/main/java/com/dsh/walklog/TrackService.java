package com.dsh.walklog;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.util.List;

/**
 * 前台服务：散步期间持续拿 GPS 定位 + 计步传感器 + 听歌状态，并更新通知栏。
 * 暂停时释放 GPS / 传感器 / 唤醒锁（省电），继续时重新接上。
 */
public class TrackService extends Service implements LocationListener, SensorEventListener {
    public static final String ACTION_START = "com.dsh.walklog.START";
    public static final String ACTION_PAUSE = "com.dsh.walklog.PAUSE";
    public static final String ACTION_RESUME = "com.dsh.walklog.RESUME";
    public static final String ACTION_STOP = "com.dsh.walklog.STOP_SAVE";
    public static final String ACTION_STOP_DISCARD = "com.dsh.walklog.STOP_DISCARD";
    static final String CHANNEL = "walklog_track";
    static final int NID = 11;
    private static final long NOTIF_EVERY = 1000;   // 通知栏每秒刷新一次
    private static final long SNAP_EVERY = 5000;

    private static TrackService live;
    private LocationManager lm;
    private SensorManager sm;
    private MediaSessionManager msm;
    private MediaSessionManager.OnActiveSessionsChangedListener mediaListener;
    private PowerManager.WakeLock wake;
    private final Handler h = new Handler(Looper.getMainLooper());
    private long lastNotif = 0, lastSnap = 0;
    private boolean started = false, tracking = false;
    private long lastMediaPoll = 0;

    private final Runnable tick = new Runnable() {
        public void run() {
            if (!started) return;
            long now = System.currentTimeMillis();
            if (now - lastNotif >= NOTIF_EVERY) { lastNotif = now; updateNotif(); }
            if (now - lastSnap >= SNAP_EVERY) { lastSnap = now; Tracker.get(TrackService.this).persistSnapshot(); }
            h.postDelayed(this, 1000);
        }
    };

    public static void requestMediaPoll(android.content.Context c) {
        try {
            TrackService s = live;
            if (s != null && s.started) s.pollMedia();
            else c.startService(new Intent(c, TrackService.class).setAction(ACTION_START));
        } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "散步记录", NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                ch.setSound(null, null);
                ch.setDescription("散步进行中的实时数据");
                NotificationManager nm = getSystemService(NotificationManager.class);
                if (nm != null) nm.createNotificationChannel(ch);
            } catch (Throwable ignored) {}
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? null : intent.getAction();
        Tracker t = Tracker.get(this);
        live = this;
        if (ACTION_STOP.equals(a) || ACTION_STOP_DISCARD.equals(a)) {
            t.stop(ACTION_STOP.equals(a));
            stopTracking();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_PAUSE.equals(a)) {
            t.pause();
            stopTracking();          // 暂停：停掉 GPS / 计步 / 唤醒锁
            try { startForeground(NID, buildNotif()); } catch (Throwable ignored) {}
            return START_NOT_STICKY;
        }
        if (ACTION_RESUME.equals(a)) {
            t.resume();
        }
        if (!t.walker().isActive()) { stopSelf(); return START_NOT_STICKY; }

        try {
            startForeground(NID, buildNotif());
        } catch (Throwable e) {
            try { startForeground(NID, buildNotif(), 0); }
            catch (Throwable e2) { stopSelf(); return START_NOT_STICKY; }
        }
        if (!started) {
            started = true;
            t.setServiceOn(true);
            h.postDelayed(tick, 1000);
        }
        if (a == null || ACTION_START.equals(a) || ACTION_RESUME.equals(a)) {
            if (!t.walker().isPaused()) startTracking();
        }
        return START_NOT_STICKY;
    }

    /* ---------------- 定位 + 计步 ---------------- */

    private void startTracking() {
        Tracker t = Tracker.get(this);
        if (!t.walker().isActive() || t.walker().isPaused()) return;
        if (tracking) return;
        tracking = true;

        boolean fine = hasPerm(Manifest.permission.ACCESS_FINE_LOCATION);
        boolean coarse = hasPerm(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (lm != null && (fine || coarse)) {
            try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0f, this, Looper.getMainLooper()); } catch (Throwable ignored) {}
            try { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000, 5.0f, this, Looper.getMainLooper()); } catch (Throwable ignored) {}
            try {
                Location last = null;
                if (fine) last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                if (last == null && coarse) last = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
                if (last != null) {
                    long age = System.currentTimeMillis() - last.getTime();
                    if (age >= 0 && age < 15000) {
                        t.walker().onLocation(last.getLatitude(), last.getLongitude(), System.currentTimeMillis(),
                                last.getAccuracy(), last.hasAccuracy());
                        t.persistSnapshot();
                    }
                }
            } catch (Throwable ignored) {}
        }

        boolean canStep = Build.VERSION.SDK_INT < 29 || hasPerm(Manifest.permission.ACTIVITY_RECOGNITION);
        if (sm != null && canStep) {
            Sensor stepCounter = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
            Sensor stepDetector = sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR);
            if (stepCounter != null) sm.registerListener(this, stepCounter, SensorManager.SENSOR_DELAY_NORMAL);
            else if (stepDetector != null) sm.registerListener(this, stepDetector, SensorManager.SENSOR_DELAY_NORMAL);
        }

        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "walklog:track");
                wake.setReferenceCounted(false);
                wake.acquire(4 * 60 * 60 * 1000L);
            }
        } catch (Throwable ignored) {}

        startMedia();
    }

    private void stopTracking() {
        tracking = false;
        try { if (lm != null) lm.removeUpdates(this); } catch (Throwable ignored) {}
        try { if (sm != null) sm.unregisterListener(this); } catch (Throwable ignored) {}
        try { if (wake != null && wake.isHeld()) wake.release(); } catch (Throwable ignored) {}
        wake = null;
        stopMedia();
    }

    private boolean hasPerm(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    /* ---------------- 听歌状态 ---------------- */

    private void startMedia() {
        if (Build.VERSION.SDK_INT < 27) return;
        try {
            if (!Tracker.get(this).mediaAccess()) return;
            if (msm == null) msm = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
            if (msm == null) return;
            if (mediaListener == null) {
                mediaListener = new MediaSessionManager.OnActiveSessionsChangedListener() {
                    public void onActiveSessionsChanged(List<MediaController> controllers) { pollMedia(); }
                };
                msm.addOnActiveSessionsChangedListener(mediaListener,
                        new ComponentName(this, NowPlayingService.class), h);
            }
            pollMedia();
        } catch (Throwable ignored) {}
    }

    private void stopMedia() {
        try {
            if (msm != null && mediaListener != null) msm.removeOnActiveSessionsChangedListener(mediaListener);
        } catch (Throwable ignored) {}
        mediaListener = null;
        try {
            if (starter != null) h.removeCallbacks(starter);
        } catch (Throwable ignored) {}
    }

    private final Runnable starter = new Runnable() {
        public void run() { pollMedia(); }
    };

    private void pollMedia() {
        long now = System.currentTimeMillis();
        if (now - lastMediaPoll < 800) return;
        lastMediaPoll = now;
        Tracker t = Tracker.get(this);
        if (!t.walker().isActive() || t.walker().isPaused()) return;
        String title = null, artist = null, app = null;
        try {
            if (Build.VERSION.SDK_INT >= 27 && msm != null) {
                List<MediaController> list = msm.getActiveSessions(new ComponentName(this, NowPlayingService.class));
                if (list != null) {
                    for (MediaController mc : list) {
                        if (mc == null) continue;
                        PlaybackState ps = mc.getPlaybackState();
                        int state = ps == null ? PlaybackState.STATE_NONE : ps.getState();
                        boolean playing = state == PlaybackState.STATE_PLAYING;
                        if (!playing) continue;
                        MediaMetadata md = mc.getMetadata();
                        if (md == null) continue;
                        String ti = md.getString(MediaMetadata.METADATA_KEY_TITLE);
                        if (ti == null || ti.isEmpty()) continue;
                        title = ti;
                        artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
                        if (artist == null || artist.isEmpty()) artist = md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
                        app = appLabel(mc.getPackageName());
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {}
        t.walker().onNowPlaying(title, artist, app, now);
        // 有歌在播时，顺便每秒续一次时长
        if (title != null) {
            try { h.removeCallbacks(starter); h.postDelayed(starter, 1000); } catch (Throwable ignored) {}
        }
    }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            CharSequence lbl = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            if (lbl != null) return lbl.toString();
        } catch (Throwable ignored) {}
        return pkg == null ? "" : pkg;
    }

    /* ---------------- 通知 ---------------- */

    private Notification buildNotif() {
        Tracker t = Tracker.get(this);
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int fl = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, fl);
        Intent stop = new Intent(this, TrackService.class).setAction(ACTION_STOP);
        PendingIntent sp = PendingIntent.getService(this, 1, stop, fl);

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CHANNEL);
        else b = new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(t.notifText())
                .setContentText("点按返回 App；这里可直接结束并保存")
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE);
        if (t.walker().isPaused()) {
            Intent res = new Intent(this, TrackService.class).setAction(ACTION_RESUME);
            PendingIntent rp = PendingIntent.getService(this, 2, res, fl);
            b.addAction(0, "继续", rp);
        } else {
            Intent pz = new Intent(this, TrackService.class).setAction(ACTION_PAUSE);
            PendingIntent pp = PendingIntent.getService(this, 3, pz, fl);
            b.addAction(0, "暂停", pp);
        }
        b.addAction(0, "结束并保存", sp);
        return b.build();
    }

    private void updateNotif() {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.notify(NID, buildNotif());
        } catch (Throwable ignored) {}
    }

    /* ---------------- 回调 ---------------- */

    @Override
    public void onLocationChanged(Location loc) {
        if (loc == null) return;
        Tracker t = Tracker.get(this);
        boolean ok = t.walker().onLocation(loc.getLatitude(), loc.getLongitude(), loc.getTime(),
                loc.getAccuracy(), loc.hasAccuracy());
        if (ok) t.persistSnapshot();
    }

    @Override public void onSensorChanged(SensorEvent e) {
        if (e == null || e.values == null || e.values.length == 0) return;
        Tracker t = Tracker.get(this);
        if (e.sensor != null && e.sensor.getType() == Sensor.TYPE_STEP_COUNTER) {
            t.walker().onStepCounter(e.values[0]);
        } else if (e.sensor != null && e.sensor.getType() == Sensor.TYPE_STEP_DETECTOR) {
            t.walker().onStepDetected();
        }
    }
    @Override public void onAccuracyChanged(Sensor s, int a) {}
    @Override public void onProviderEnabled(String p) {}
    @Override public void onProviderDisabled(String p) {}
    @Override public void onStatusChanged(String p, int st, Bundle b) {}

    @Override
    public void onDestroy() {
        stopTracking();
        live = null;
        try { Tracker.get(this).setServiceOn(false); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
