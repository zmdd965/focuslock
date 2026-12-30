package com.dsh.focuslock;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * v2.0：用量不再由本地计时累加，而是由 MonitorService 从系统 UsageStats 读取当日前台时长后写入 usedMs。
 * 宽限窗口用「基线」实现：roundBaseMs = 开宽限那一刻的系统累计用量，
 * 本轮已用 = usedMs - roundBaseMs —— 因为系统用量清不掉，只能靠基线截断。
 */
public class Store {

    public static class Item {
        public String pkg = "";
        public String label = "";
        public String goal = "";
        public int limitMin = 30;
        public boolean done = false;
        /** 系统统计的「当日累计前台用量」（毫秒），由 MonitorService 周期性写入 */
        public long usedMs = 0;
        /** 宽限开始时的系统累计用量基线；配合 roundCapMs>0 表示当前处在宽限窗口 */
        public long roundBaseMs = 0;
        /** 宽限窗口上限（毫秒），目前固定 5 分钟；0 表示不在宽限中 */
        public long roundCapMs = 0;
        public String day = "";

        public boolean inRound() {
            return roundCapMs > 0;
        }

        /** 本轮已用：正常=系统当日累计；宽限=累计减去基线 */
        public long roundUsedMs() {
            if (!inRound()) return usedMs;
            return Math.max(0, usedMs - roundBaseMs);
        }

        /** 当前生效上限：宽限优先 */
        public int capMs() {
            return inRound() ? (int) roundCapMs : limitMin * 60 * 1000;
        }

        public int limitMs() {
            return limitMin * 60 * 1000;
        }

        /** UI 展示用原始毫秒（用于不足 1 分钟显示秒数） */
        public long shownUsedMs() {
            return roundUsedMs();
        }

        public int usedMin() {
            return (int) (roundUsedMs() / 60000);
        }

        public int capMin() {
            return capMs() / 60000;
        }

        public boolean exhausted() {
            return roundUsedMs() >= capMs();
        }
    }

    private static final String PREF = "focuslock";

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    public static List<Item> load(Context c) {
        List<Item> out = new ArrayList<>();
        String raw = sp(c).getString("items", "[]");
        String td = today();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Item it = new Item();
                it.pkg = o.optString("pkg");
                it.label = o.optString("label");
                it.goal = o.optString("goal");
                it.limitMin = o.optInt("limit", 30);
                it.day = o.optString("day", "");
                it.usedMs = o.optLong("used", 0);
                it.roundBaseMs = o.optLong("rbase", 0);
                it.roundCapMs = o.optLong("rcap", 0);
                it.done = o.optBoolean("done", false);
                if (!td.equals(it.day)) {          // 跨天：系统统计本身也会归零，这里同步清宽限/完成态
                    it.usedMs = 0;
                    it.roundBaseMs = 0;
                    it.roundCapMs = 0;
                    it.done = false;
                    it.day = td;
                }
                out.add(it);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void save(Context c, List<Item> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Item it : list) {
                JSONObject o = new JSONObject();
                o.put("pkg", it.pkg);
                o.put("label", it.label);
                o.put("goal", it.goal);
                o.put("limit", it.limitMin);
                o.put("day", it.day.isEmpty() ? today() : it.day);
                o.put("used", it.usedMs);
                o.put("rbase", it.roundBaseMs);
                o.put("rcap", it.roundCapMs);
                o.put("done", it.done);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        sp(c).edit().putString("items", arr.toString()).apply();
    }

    public static Item find(Context c, String pkg) {
        if (pkg == null) return null;
        for (Item it : load(c)) {
            if (pkg.equals(it.pkg)) return it;
        }
        return null;
    }

    /** 服务批量写入系统用量，一次落盘 */
    public static void saveUsage(Context c, List<Item> list) {
        save(c, list);
    }

    /** 开一个宽限窗口：以当前系统累计用量为基线，本轮上限 5 分钟 */
    public static void beginRound(Context c, String pkg, long sysUsedMs, long capMs) {
        List<Item> list = load(c);
        for (Item it : list) {
            if (pkg.equals(it.pkg)) {
                it.usedMs = sysUsedMs;
                it.roundBaseMs = sysUsedMs;
                it.roundCapMs = capMs;
                break;
            }
        }
        save(c, list);
    }

    /** 新增/修改额度时作废宽限窗口；用量交给下一次系统查询覆盖 */
    public static void clearRound(Context c, String pkg) {
        List<Item> list = load(c);
        for (Item it : list) {
            if (pkg.equals(it.pkg)) {
                it.roundBaseMs = 0;
                it.roundCapMs = 0;
                break;
            }
        }
        save(c, list);
    }

    public static void resetUsed(Context c, String pkg) {
        List<Item> list = load(c);
        for (Item it : list) {
            if (pkg.equals(it.pkg)) {
                it.usedMs = 0;
                it.roundBaseMs = 0;
                it.roundCapMs = 0;   // 手动清零：下一次系统查询会重新覆盖 usedMs
            }
        }
        save(c, list);
    }

    public static void setDone(Context c, String pkg, boolean done) {
        List<Item> list = load(c);
        for (Item it : list) {
            if (pkg.equals(it.pkg)) it.done = done;
        }
        save(c, list);
    }

    public static void upsert(Context c, Item item) {
        List<Item> list = load(c);
        boolean found = false;
        for (Item it : list) {
            if (it.pkg.equals(item.pkg)) {
                it.label = item.label;
                it.goal = item.goal;
                it.limitMin = item.limitMin;
                found = true;
            }
        }
        if (!found) list.add(item);
        save(c, list);
    }

    public static void remove(Context c, String pkg) {
        List<Item> list = load(c);
        List<Item> keep = new ArrayList<>();
        for (Item it : list) {
            if (!it.pkg.equals(pkg)) keep.add(it);
        }
        save(c, keep);
    }

    public static boolean screenReminder(Context c) {
        return sp(c).getBoolean("screen_reminder", false);   // 默认关闭
    }

    public static void setScreenReminder(Context c, boolean v) {
        sp(c).edit().putBoolean("screen_reminder", v).apply();
    }

    /** 服务心跳：每轮写一次，用来判断服务是否还在跑 */
    public static void heartbeat(Context c) {
        sp(c).edit().putLong("hb", System.currentTimeMillis()).apply();
    }

    public static long heartbeatAt(Context c) {
        return sp(c).getLong("hb", 0);
    }

    /** 最近一次成功查询系统使用统计的时间 */
    public static void noteQueryAt(Context c) {
        sp(c).edit().putLong("query_at", System.currentTimeMillis()).apply();
    }

    public static long queryAt(Context c) {
        return sp(c).getLong("query_at", 0);
    }

    public static void noteError(Context c, String msg) {
        sp(c).edit()
                .putString("last_error", msg)
                .putLong("err_at", System.currentTimeMillis())
                .apply();
    }

    public static String lastError(Context c) {
        return sp(c).getString("last_error", "");
    }

    public static long errAt(Context c) {
        return sp(c).getLong("err_at", 0);
    }
}
