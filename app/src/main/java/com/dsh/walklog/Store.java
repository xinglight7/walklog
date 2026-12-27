package com.dsh.walklog;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/** 本地存储：只存在 App 自己的私有目录里。 */
public class Store {
    private final SharedPreferences sp;

    Store(Context c) {
        sp = c.getSharedPreferences("walklog_store", Context.MODE_PRIVATE);
    }

    public synchronized JSONObject profile() {
        String s = sp.getString("profile", "");
        if (s != null && !s.isEmpty()) {
            try { return new JSONObject(s); } catch (Exception ignored) {}
        }
        JSONObject d = new JSONObject();
        try {
            d.put("h", 170);
            d.put("w", 60);
            d.put("s", "m");
            d.put("set", false);
        } catch (Exception ignored) {}
        return d;
    }

    public synchronized void setProfile(JSONObject p) {
        sp.edit().putString("profile", p.toString()).apply();
    }

    public synchronized JSONArray walks() {
        String s = sp.getString("walks", "");
        if (s != null && !s.isEmpty()) {
            try { return new JSONArray(s); } catch (Exception ignored) {}
        }
        return new JSONArray();
    }

    public synchronized void setWalks(JSONArray a) {
        sp.edit().putString("walks", a.toString()).apply();
    }

    /** 新记录排最前 */
    public synchronized void addWalk(JSONObject w) {
        JSONArray a = walks();
        JSONArray n = new JSONArray();
        n.put(w);
        for (int i = 0; i < a.length(); i++) n.put(a.opt(i));
        setWalks(n);
    }

    public synchronized void replaceWalk(String id, JSONObject w) {
        JSONArray a = walks();
        JSONArray n = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && id != null && id.equals(o.optString("id"))) {
                if (w != null) n.put(w);
            } else if (o != null) {
                n.put(o);
            }
        }
        setWalks(n);
    }

    public synchronized JSONObject findWalk(String id) {
        JSONArray a = walks();
        for (int i = 0; i < a.length(); i++) {
            JSONObject w = a.optJSONObject(i);
            if (w != null && id != null && id.equals(w.optString("id"))) return w;
        }
        return null;
    }

    public synchronized void deleteWalk(String id) {
        replaceWalk(id, null);
    }

    /** 正在进行的散步快照（进程被系统杀掉后能接着记） */
    public synchronized String active() {
        String s = sp.getString("active", "");
        return s == null ? "" : s;
    }

    public synchronized void setActive(String s) {
        sp.edit().putString("active", s == null ? "" : s).apply();
    }
}
