package com.dsh.focuslock;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class MainActivity extends Activity {

    private LinearLayout listBox;
    private TextView statusBox;
    private Switch reminderSwitch;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable uiTick = new Runnable() {
        @Override public void run() {
            refresh();
            ui.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(buildRoot());
        refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        startMonitor();
        refresh();
        ui.removeCallbacks(uiTick);
        ui.post(uiTick);
    }

    /** 拉起用量监控前台服务（重复调用无副作用） */
    private void startMonitor() {
        Intent i = new Intent(this, MonitorService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i);
            else startService(i);
        } catch (Throwable ignored) { }
    }

    @Override protected void onPause() {
        super.onPause();
        ui.removeCallbacks(uiTick);
    }

    // ---------------- UI ----------------

    private View buildRoot() {
        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0E1014"));
        root.setPadding(dp(20), dp(28), dp(20), dp(40));
        sv.addView(root);

        TextView title = new TextView(this);
        title.setText("专注锁");
        title.setTextColor(Color.WHITE);
        title.setTextSize(26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("锁住分心的 App，把目标摆在眼前");
        sub.setTextColor(Color.parseColor("#8A94A6"));
        sub.setTextSize(14);
        sub.setPadding(0, dp(6), 0, dp(18));
        root.addView(sub);

        statusBox = new TextView(this);
        statusBox.setTextSize(14);
        statusBox.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable card = new GradientDrawable();
        card.setColor(Color.parseColor("#1A1E26"));
        card.setCornerRadius(dp(14));
        statusBox.setBackground(card);
        statusBox.setTextColor(Color.parseColor("#C9D1DC"));
        root.addView(statusBox);

        LinearLayout permRow = new LinearLayout(this);
        permRow.setOrientation(LinearLayout.HORIZONTAL);
        permRow.setPadding(0, dp(12), 0, dp(6));
        root.addView(permRow);

        Button acc = pill("使用统计权限", "#2A3240", Color.WHITE);
        acc.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                    toast("找到「专注锁」并允许查看使用情况");
                } catch (Throwable t) {
                    toast("此机型无该设置页，请到设置里搜「使用情况访问」");
                }
            }
        });
        permRow.addView(acc, lp(0, dp(44), 1f, dp(4)));

        Button ovl = pill("悬浮窗权限", "#2A3240", Color.WHITE);
        ovl.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            }
        });
        permRow.addView(ovl, lp(0, dp(44), 1f, dp(4)));

        LinearLayout switchRow = new LinearLayout(this);
        switchRow.setOrientation(LinearLayout.HORIZONTAL);
        switchRow.setGravity(Gravity.CENTER_VERTICAL);
        switchRow.setPadding(0, dp(16), 0, dp(10));
        root.addView(switchRow);

        TextView swLabel = new TextView(this);
        swLabel.setText("解锁时弹出目标提醒（默认关，嫌烦就别开）");
        swLabel.setTextColor(Color.parseColor("#C9D1DC"));
        swLabel.setTextSize(15);
        switchRow.addView(swLabel, lp(0, dp(44), 1f, 0));

        reminderSwitch = new Switch(this);
        reminderSwitch.setChecked(Store.screenReminder(this));
        reminderSwitch.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Store.setScreenReminder(MainActivity.this, reminderSwitch.isChecked());
            }
        });
        switchRow.addView(reminderSwitch);

        Button add = pill("+ 添加要锁的应用", "#FFD479", Color.parseColor("#111111"));
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickApps(); }
        });
        LinearLayout.LayoutParams alp = lp(LinearLayout.LayoutParams.MATCH_PARENT, dp(50), 0, dp(10));
        alp.topMargin = dp(6);
        root.addView(add, alp);

        Button test = pill("测试遮罩能否显示", "#2A3240", Color.parseColor("#C9D1DC"));
        test.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { testOverlay(); }
        });
        root.addView(test, lp(LinearLayout.LayoutParams.MATCH_PARENT, dp(46), 0, dp(8)));

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dp(14), 0, 0);
        root.addView(listBox);

        return sv;
    }

    private void refresh() {
        boolean usage = hasUsageAccess();
        boolean ovl = Settings.canDrawOverlays(this);
        long hb = Store.heartbeatAt(this);
        long age = hb == 0 ? -1 : (System.currentTimeMillis() - hb) / 1000;
        String alive = age < 0 ? "从未运行" : (age <= 45 ? "运行中" : ("已停止 " + age + " 秒"));

        long qa = Store.queryAt(this);
        long qAge = qa == 0 ? -1 : (System.currentTimeMillis() - qa) / 1000;

        StringBuilder s = new StringBuilder();
        s.append("使用统计权限：").append(usage ? "已开启" : "未开启").append('\n');
        s.append("悬浮窗权限：").append(ovl ? "已授权" : "未授权").append('\n');
        s.append("监控服务：").append(alive);
        s.append("　最近查询：").append(qAge < 0 ? "无" : qAge + " 秒前");
        s.append("\n数据来源：系统屏幕使用时间（无需无障碍）");

        long ea = Store.errAt(this);
        if (ea > 0 && System.currentTimeMillis() - ea < 3600_000) {
            s.append("\n最近异常：").append(Store.lastError(this));
        }
        if (!usage || !ovl) s.append("\n\n点上面两个按钮补齐，否则锁不上。");
        statusBox.setText(s.toString());

        listBox.removeAllViews();
        List<Store.Item> list = Store.load(this);
        if (list.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("还没有锁定任何应用。\n点「+ 添加要锁的应用」，选一个最容易分心的，比如短视频或游戏。");
            empty.setTextColor(Color.parseColor("#6C7686"));
            empty.setTextSize(14);
            empty.setLineSpacing(dp(6), 1f);
            empty.setPadding(0, dp(10), 0, dp(10));
            listBox.addView(empty);
            return;
        }
        for (Store.Item it : list) listBox.addView(row(it));
    }

    private View row(final Store.Item it) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#1A1E26"));
        bg.setCornerRadius(dp(14));
        card.setBackground(bg);
        LinearLayout.LayoutParams clp = lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0, dp(6));
        clp.bottomMargin = dp(10);
        card.setLayoutParams(clp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(head);

        android.widget.ImageView ic = new android.widget.ImageView(this);
        try { ic.setImageDrawable(getPackageManager().getApplicationIcon(it.pkg)); }
        catch (Exception ignored) { }
        LinearLayout.LayoutParams iclp = new LinearLayout.LayoutParams(dp(34), dp(34));
        iclp.rightMargin = dp(10);
        head.addView(ic, iclp);

        TextView name = new TextView(this);
        name.setText(it.label);
        name.setTextColor(Color.WHITE);
        name.setTextSize(17);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(name, lp(0, dp(30), 1f, 0));

        TextView stat = new TextView(this);
        String used = it.usedMs < 60000
                ? (it.usedMs / 1000) + " 秒"
                : it.usedMin() + " 分钟";
        stat.setText(used + " / " + it.capMin() + " 分"
                + (it.inRound() ? "（宽限）" : "")
                + (it.done ? "  ✔ 已完成" : (it.exhausted() ? "  ⛔ 已锁" : "")));
        stat.setTextColor(it.done ? Color.parseColor("#5AD08A")
                : (it.exhausted() ? Color.parseColor("#FF6B6B") : Color.parseColor("#8A94A6")));
        stat.setTextSize(13);
        head.addView(stat);

        TextView goal = new TextView(this);
        goal.setText(it.goal.isEmpty() ? "未设置目标" : "目标：" + it.goal);
        goal.setTextColor(it.goal.isEmpty() ? Color.parseColor("#5A6472") : Color.parseColor("#FFD479"));
        goal.setTextSize(15);
        goal.setPadding(0, dp(8), 0, dp(4));
        goal.setLineSpacing(dp(4), 1f);
        card.addView(goal);

        TextView pkgView = new TextView(this);
        pkgView.setText(it.pkg);
        pkgView.setTextColor(Color.parseColor("#4E5866"));
        pkgView.setTextSize(11);
        pkgView.setPadding(0, 0, 0, dp(8));
        card.addView(pkgView);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(actions);

        Button edit = pill("编辑", "#2A3240", Color.WHITE);
        edit.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { editDialog(it); }
        });
        actions.addView(edit, lp(0, dp(40), 1f, dp(4)));

        Button done = pill(it.done ? "标记未完成" : "标记完成", "#2A3240",
                it.done ? Color.parseColor("#5AD08A") : Color.WHITE);
        done.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Store.setDone(MainActivity.this, it.pkg, !it.done);
                refresh();
            }
        });
        actions.addView(done, lp(0, dp(40), 1f, dp(4)));

        Button del = pill("移除", "#2A3240", Color.parseColor("#FF6B6B"));
        del.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Store.remove(MainActivity.this, it.pkg);
                refresh();
            }
        });
        actions.addView(del, lp(0, dp(40), 1f, dp(4)));

        return card;
    }

    // ---------------- 交互 ----------------

    /** 立刻盖一层遮罩 2.5 秒，验证悬浮窗权限与置顶能力是否真的可用 */
    private void testOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            toast("没有悬浮窗权限，先点上面的「悬浮窗权限」授权");
            return;
        }
        final android.view.WindowManager wm =
                (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
        LinearLayout v = new LinearLayout(this);
        v.setBackgroundColor(Color.parseColor("#F2131116"));
        v.setGravity(Gravity.CENTER);
        TextView t = new TextView(this);
        t.setText("遮罩正常 ✔");
        t.setTextColor(Color.parseColor("#FFD479"));
        t.setTextSize(26);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        v.addView(t);

        android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                android.view.WindowManager.LayoutParams.MATCH_PARENT,
                android.view.WindowManager.LayoutParams.MATCH_PARENT,
                android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        try {
            wm.addView(v, lp);
        } catch (Exception e) {
            toast("加不上遮罩：" + e.getClass().getSimpleName());
            return;
        }
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                try { wm.removeView(v); } catch (Exception ignored) { }
                toast("如果刚才看到了金色「遮罩正常」，说明权限没问题");
            }
        }, 2500);
    }

    private void pickApps() {
        final AppPickerDialog dlg = new AppPickerDialog(this, new AppPickerDialog.OnPicked() {
            @Override public void onPicked(java.util.List<Store.Item> picked) {
                for (Store.Item it : picked) Store.upsert(MainActivity.this, it);
                refresh();
                if (picked.size() == 1) {
                    // 只选了一个，直接进编辑，省得用户再找
                    Store.Item cur = Store.find(MainActivity.this, picked.get(0).pkg);
                    if (cur != null) editDialog(cur);
                } else if (picked.size() > 1) {
                    toast("已添加 " + picked.size() + " 个，逐个点「编辑」写目标和时长");
                }
            }
        });
        dlg.show();
    }

    private void editDialog(final Store.Item it) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(18), dp(24), dp(8));

        TextView t1 = new TextView(this);
        t1.setText("每日可用时长（分钟）");
        t1.setTextColor(Color.parseColor("#8A94A6"));
        t1.setTextSize(13);
        box.addView(t1);

        final EditText limit = new EditText(this);
        limit.setInputType(InputType.TYPE_CLASS_NUMBER);
        limit.setText(String.valueOf(it.limitMin));
        box.addView(limit);

        TextView t2 = new TextView(this);
        t2.setText("打开时挡在你面前的那句话（目标）");
        t2.setTextColor(Color.parseColor("#8A94A6"));
        t2.setTextSize(13);
        t2.setPadding(0, dp(14), 0, 0);
        box.addView(t2);

        final EditText goal = new EditText(this);
        goal.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        goal.setMinLines(2);
        goal.setText(it.goal);
        goal.setHint("例：今天写完 800 字周报再刷");
        box.addView(goal);

        new AlertDialog.Builder(this)
                .setTitle(it.label)
                .setView(box)
                .setNegativeButton("取消", null)
                .setNeutralButton("清零今日用量", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        Store.resetUsed(MainActivity.this, it.pkg);
                        refresh();
                    }
                })
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        int m = 30;
                        try { m = Integer.parseInt(limit.getText().toString().trim()); }
                        catch (Exception ignored) { }
                        if (m < 1) m = 1;
                        Store.Item cur = Store.find(MainActivity.this, it.pkg);
                        if (cur == null) cur = it;
                        cur.limitMin = m;
                        cur.goal = goal.getText().toString().trim();
                        Store.upsert(MainActivity.this, cur);
                        Store.clearRound(MainActivity.this, cur.pkg);  // 改了上限，宽限窗口作废
                        refresh();
                    }
                })
                .show();
    }

    // ---------------- 工具 ----------------

    private boolean hasUsageAccess() {
        try {
            AppOpsManager aom = (AppOpsManager) getSystemService(APP_OPS_SERVICE);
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

    private Button pill(String text, String bgColor, int textColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(textColor);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor(bgColor));
        g.setCornerRadius(dp(22));
        b.setBackground(g);
        return b;
    }

    private LinearLayout.LayoutParams lp(int w, int h, float weight, int margin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.weight = weight;
        p.setMargins(margin, 0, margin, 0);
        return p;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
