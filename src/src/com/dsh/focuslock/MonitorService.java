package com.dsh.focuslock;

import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * v2.0：不再依赖无障碍服务。
 * 每 15 秒通过系统 UsageStats 读取各被锁 App 的当日前台时长；只有「超时」这一刻才弹悬浮窗，
 * 且同一次使用不重复弹（靠 lastTimeUsed 判断是否又打开了一次）。
 */
public class MonitorService extends Service {

    private static final long POLL_MS = 15_000;      // 轮询间隔
    private static final long GRACE_MS = 5 * 60 * 1000;

    private WindowManager wm;
    private View blockView;
    private String blockedPkg = "";
    private final Handler handler = new Handler(Looper.getMainLooper());

    /** 通过系统使用事件维护的「当前前台包名」 */
    private String fgPkg = "";
    /** 上次读取系统使用事件的时间戳 */
    private long lastEventQuery = 0;
    /** 本次进入某个 App 是否已经弹过：每次重新进入（MOVE_TO_FOREGROUND）会清掉 */
    private final Map<String, Boolean> poppedThisVisit = new HashMap<>();

    private final Runnable poller = new Runnable() {
        @Override public void run() {
            try {
                poll();
            } catch (Throwable t) {
                Store.noteError(MonitorService.this,
                        t.getClass().getSimpleName() + ": " + t.getMessage());
            } finally {
                handler.removeCallbacks(this);
                handler.postDelayed(this, POLL_MS);
            }
        }
    };

    private final BroadcastReceiver unlockReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!Store.screenReminder(MonitorService.this)) return;
            handler.postDelayed(new Runnable() {
                @Override public void run() { showReminder(); }
            }, 900);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        startAsForeground();
        IntentFilter f = new IntentFilter(Intent.ACTION_USER_PRESENT);
        try { registerReceiver(unlockReceiver, f); } catch (Exception ignored) { }
        handler.post(poller);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        try { unregisterReceiver(unlockReceiver); } catch (Exception ignored) { }
        hideBlock();
        hideReminder();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    // ---------------- 核心轮询 ----------------

    private void poll() {
        Store.heartbeat(this);

        if (!hasUsageAccess()) {
            Store.noteError(this, "未授予「使用情况访问」权限");
            return;
        }

        // 先用系统使用事件校正「当前前台是谁」——只在真正进入被锁 App 的那一刻弹卡
        updateForeground();

        Map<String, UsageStats> stats = queryToday();
        if (stats == null) {
            Store.noteError(this, "系统未返回使用统计（可能尚未产生数据）");
            return;
        }
        Store.noteQueryAt(this);

        List<Store.Item> list = Store.load(this);
        for (Store.Item it : list) {
            UsageStats s = stats.get(it.pkg);
            long used = s == null ? 0 : s.getTotalTimeInForeground();
            it.usedMs = used;
            if (it.done) continue;

            // 核心：只有「当前就在用这个 App」+「额度已用完」+「本次进入还没弹过」才弹
            if (!it.pkg.equals(fgPkg)) continue;
            if (!it.exhausted()) continue;
            if (Boolean.TRUE.equals(poppedThisVisit.get(it.pkg))) continue;

            showBlock(it);
            poppedThisVisit.put(it.pkg, true);
        }
        Store.saveUsage(this, list);
    }

    /**
     * 读取系统使用事件（MOVE_TO_FOREGROUND / MOVE_TO_BACKGROUND）维护当前前台包名。
     * 这是系统「屏幕使用时间」自己用的通道，比无障碍轻得多，也不需要读取屏幕内容。
     */
    private void updateForeground() {
        try {
            UsageStatsManager usm =
                    (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return;
            long now = System.currentTimeMillis();
            long from = lastEventQuery == 0 ? now - 60_000 : lastEventQuery;
            android.app.usage.UsageEvents events = usm.queryEvents(from, now);
            if (events == null) return;
            lastEventQuery = now;

            android.app.usage.UsageEvents.Event e =
                    new android.app.usage.UsageEvents.Event();
            while (events.hasNextEvent()) {
                events.getNextEvent(e);
                String pkg = e.getPackageName();
                if (pkg == null) continue;
                if (e.getEventType() == android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND
                        || e.getEventType() == android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED) {
                    fgPkg = pkg;
                    // 新的一次进入：允许再弹一次
                    poppedThisVisit.remove(pkg);
                } else if (e.getEventType() == android.app.usage.UsageEvents.Event.MOVE_TO_BACKGROUND
                        || e.getEventType() == android.app.usage.UsageEvents.Event.ACTIVITY_PAUSED) {
                    if (pkg.equals(fgPkg)) fgPkg = "";
                }
            }
        } catch (Throwable t) {
            Store.noteError(this, "events: " + t.getClass().getSimpleName());
        }
    }

    /** 查询当天 0 点到现在的使用统计 */
    private Map<String, UsageStats> queryToday() {
        try {
            UsageStatsManager usm =
                    (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return null;
            Calendar c = Calendar.getInstance();
            c.set(Calendar.HOUR_OF_DAY, 0);
            c.set(Calendar.MINUTE, 0);
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            long start = c.getTimeInMillis();
            long end = System.currentTimeMillis();
            List<UsageStats> raw = usm.queryUsageStats(
                    UsageStatsManager.INTERVAL_DAILY, start, end);
            Map<String, UsageStats> map = new HashMap<>();
            if (raw != null) {
                for (UsageStats s : raw) {
                    if (s != null && s.getPackageName() != null) {
                        map.put(s.getPackageName(), s);
                    }
                }
            }
            return map;
        } catch (Throwable t) {
            Store.noteError(this, "queryUsage: " + t.getClass().getSimpleName());
            return null;
        }
    }

    private boolean hasUsageAccess() {
        try {
            AppOpsManager aom = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
            if (aom == null) return false;
            int mode;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                mode = aom.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        android.os.Process.myUid(), getPackageName());
            } else {
                mode = aom.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        android.os.Process.myUid(), getPackageName());
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------- 遮罩 ----------------

    private void showBlock(Store.Item it) {
        if (!Settings.canDrawOverlays(this)) {
            // 没悬浮窗权限：至少把人顶回桌面
            Toast.makeText(this, "专注锁缺少悬浮窗权限，请到系统设置授权", Toast.LENGTH_LONG).show();
            goHome();
            return;
        }
        hideBlock();
        blockedPkg = it.pkg;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F2131116"));
        root.setGravity(Gravity.CENTER);
        root.setPadding(dp(28), dp(28), dp(28), dp(28));

        TextView tag = new TextView(this);
        if (it.inRound()) {
            tag.setText(it.label + " · 宽限中 已用 "
                    + (it.roundUsedMs() / 1000) + " / " + (it.capMs() / 1000) + " 秒");
        } else {
            tag.setText(it.label + " · 今日已用 "
                    + it.usedMin() + " / " + it.capMin() + " 分钟");
        }
        tag.setTextColor(Color.parseColor("#8A94A6"));
        tag.setTextSize(15);
        tag.setGravity(Gravity.CENTER);
        root.addView(tag);

        TextView title = new TextView(this);
        title.setText("今天到这里就够了");
        title.setTextColor(Color.WHITE);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(16), 0, dp(12));
        root.addView(title);

        TextView goal = new TextView(this);
        goal.setText(it.goal.isEmpty() ? "（还没写目标，去 App 里补一句）" : "「" + it.goal + "」");
        goal.setTextColor(Color.parseColor("#FFD479"));
        goal.setTextSize(20);
        goal.setGravity(Gravity.CENTER);
        goal.setLineSpacing(dp(6), 1f);
        goal.setPadding(0, dp(6), 0, dp(30));
        root.addView(goal);

        Button go = new Button(this);
        go.setText("去做正事 →");
        go.setAllCaps(false);
        go.setTextSize(17);
        go.setTextColor(Color.parseColor("#111111"));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#FFD479"));
        bg.setCornerRadius(dp(26));
        go.setBackground(bg);
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                hideBlock();
                goHome();
                Toast.makeText(MonitorService.this, "好，回去干活", Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(go, new LinearLayout.LayoutParams(dp(230), dp(52)));

        Button second = new Button(this);
        second.setAllCaps(false);
        second.setTextSize(15);
        second.setText("再给 5 分钟");
        second.setTextColor(Color.parseColor("#FF6B6B"));
        second.setBackgroundColor(Color.TRANSPARENT);
        second.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Store.Item cur = Store.find(MonitorService.this, blockedPkg);
                if (cur != null) {
                    // 用当前系统累计用量作基线，开一个全新 5 分钟窗口
                    UsageStats s = queryOne(blockedPkg);
                    long sysUsed = s == null ? cur.usedMs : s.getTotalTimeInForeground();
                    Store.beginRound(MonitorService.this, blockedPkg, sysUsed, GRACE_MS);
                    // 宽限用完后允许再弹一次
                    poppedThisVisit.remove(blockedPkg);
                }
                hideBlock();
                Toast.makeText(MonitorService.this, "再给你 5 分钟，用完就真没了", Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(dp(240), dp(46));
        lp2.topMargin = dp(6);
        root.addView(second, lp2);

        blockView = addOverlay(root);
    }

    private UsageStats queryOne(String pkg) {
        Map<String, UsageStats> m = queryToday();
        return m == null ? null : m.get(pkg);
    }

    private void hideBlock() {
        removeOverlay(blockView);
        blockView = null;
        blockedPkg = "";
    }

    private void goHome() {
        Intent home = new Intent(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        home.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(home); } catch (Exception ignored) { }
    }

    // ---------------- 解锁提醒（默认关闭） ----------------

    private View remindView;

    private void showReminder() {
        if (remindView != null) return;
        List<Store.Item> pending = new ArrayList<>();
        for (Store.Item it : Store.load(this)) {
            if (!it.done && !it.goal.isEmpty()) pending.add(it);
        }
        if (pending.isEmpty()) return;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F2131116"));
        root.setGravity(Gravity.CENTER);
        root.setPadding(dp(30), dp(30), dp(30), dp(30));

        TextView head = new TextView(this);
        head.setText("今天还欠着 " + pending.size() + " 件事");
        head.setTextColor(Color.parseColor("#FFD479"));
        head.setTextSize(20);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(head);

        for (Store.Item it : pending) {
            TextView row = new TextView(this);
            row.setText("· " + it.goal);
            row.setTextColor(Color.parseColor("#E6EAF2"));
            row.setTextSize(16);
            row.setPadding(0, dp(8), 0, dp(8));
            root.addView(row);
        }

        Button ok = new Button(this);
        ok.setText("知道了，这就去做");
        ok.setAllCaps(false);
        ok.setTextSize(17);
        ok.setTextColor(Color.parseColor("#111111"));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#FFD479"));
        bg.setCornerRadius(dp(26));
        ok.setBackground(bg);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hideReminder(); }
        });
        root.addView(ok, new LinearLayout.LayoutParams(0, dp(52), 1f));

        remindView = addOverlay(root);
        handler.postDelayed(new Runnable() {
            @Override public void run() { hideReminder(); }
        }, 5000);
    }

    private void hideReminder() {
        removeOverlay(remindView);
        remindView = null;
    }

    // ---------------- 前台服务 / 工具 ----------------

    private void startAsForeground() {
        String channelId = "focuslock_poll";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(channelId,
                    "专注锁后台监控", NotificationManager.IMPORTANCE_MIN);
            ch.setDescription("低打扰通知，用于保持用量轮询不被系统清理");
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MainActivity.class);
        int flag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                ? PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
                : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flag);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(this, channelId);
        } else {
            b = new Notification.Builder(this);
        }
        Notification n = b.setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentTitle("专注锁运行中")
                .setContentText("正在检测应用使用时间")
                .setContentIntent(pi)
                .setPriority(Notification.PRIORITY_MIN)
                .build();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForeground(1, n);
            else startForeground(1, n);
        } catch (Throwable ignored) { }
    }

    private View addOverlay(View v) {
        if (!Settings.canDrawOverlays(this)) return null;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        try {
            wm.addView(v, lp);
            return v;
        } catch (Exception e) {
            Store.noteError(this, "overlay: " + e.getClass().getSimpleName());
            return null;
        }
    }

    private void removeOverlay(View v) {
        if (v == null) return;
        try { wm.removeView(v); } catch (Exception ignored) { }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
