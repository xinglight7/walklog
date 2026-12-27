package com.dsh.walklog;

import android.service.notification.NotificationListenerService;

/**
 * 听歌记录用的「通知使用权」入口：用户授权给这个服务后，本 App 就能读取
 * 系统活跃的媒体会话（正在播放的标题/歌手/App）。
 * 本服务自身不读任何通知内容。
 */
public class NowPlayingService extends NotificationListenerService {
    static volatile boolean connected = false;

    @Override
    public void onListenerConnected() {
        connected = true;
        try { TrackService.requestMediaPoll(getApplicationContext()); } catch (Throwable ignored) {}
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
    }
}
