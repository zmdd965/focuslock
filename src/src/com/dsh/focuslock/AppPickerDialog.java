package com.dsh.focuslock;

import android.app.Dialog;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 自定义的应用选择器：带搜索、图标、选中态，比系统 AlertDialog 好看得多 */
public class AppPickerDialog extends Dialog {

    public interface OnPicked {
        void onPicked(List<Store.Item> picked);
    }

    private static class Entry {
        String pkg;
        String label;
        Drawable icon;
    }

    private final Context ctx;
    private final OnPicked cb;
    private final List<Entry> all = new ArrayList<>();
    private final Set<String> picked = new HashSet<>();

    private LinearLayout listBox;
    private Button okBtn;
    private TextView countView;

    public AppPickerDialog(Context c, OnPicked cb) {
        super(c);
        this.ctx = c;
        this.cb = cb;
        loadApps();
        build();
    }

    private void loadApps() {
        PackageManager pm = ctx.getPackageManager();
        for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
            if (ai.packageName.equals(ctx.getPackageName())) continue;
            if (pm.getLaunchIntentForPackage(ai.packageName) == null) continue;
            Entry e = new Entry();
            e.pkg = ai.packageName;
            e.label = pm.getApplicationLabel(ai).toString();
            try { e.icon = pm.getApplicationIcon(ai.packageName); } catch (Exception ignored) { }
            all.add(e);
        }
        Collections.sort(all, new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });
    }

    private void build() {
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#14171F"));
        bg.setCornerRadius(dp(22));
        root.setBackground(bg);
        root.setPadding(dp(18), dp(18), dp(18), dp(14));

        // 标题行
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(head);

        TextView title = new TextView(ctx);
        title.setText("选择要锁的应用");
        title.setTextColor(Color.WHITE);
        title.setTextSize(19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = new TextView(ctx);
        close.setText("✕");
        close.setTextColor(Color.parseColor("#8A94A6"));
        close.setTextSize(20);
        close.setPadding(dp(12), dp(4), dp(4), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dismiss(); }
        });
        head.addView(close);

        // 搜索框
        EditText search = new EditText(ctx);
        search.setHint("搜索应用名");
        search.setHintTextColor(Color.parseColor("#5A6472"));
        search.setTextColor(Color.WHITE);
        search.setTextSize(15);
        search.setSingleLine(true);
        search.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(Color.parseColor("#1E222B"));
        sbg.setCornerRadius(dp(12));
        search.setBackground(sbg);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(14);
        root.addView(search, slp);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                render(s.toString().trim().toLowerCase(Locale.ROOT));
            }
            @Override public void afterTextChanged(Editable s) { }
        });

        // 列表
        ScrollView sv = new ScrollView(ctx);
        sv.setVerticalScrollBarEnabled(false);
        listBox = new LinearLayout(ctx);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dp(10), 0, 0);
        sv.addView(listBox);
        int h = (int) (ctx.getResources().getDisplayMetrics().heightPixels * 0.55f);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, h);
        root.addView(sv, vlp);

        // 底部
        LinearLayout foot = new LinearLayout(ctx);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = dp(10);
        root.addView(foot, flp);

        countView = new TextView(ctx);
        countView.setText("已选 0 个");
        countView.setTextColor(Color.parseColor("#8A94A6"));
        countView.setTextSize(14);
        foot.addView(countView, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        okBtn = new Button(ctx);
        okBtn.setAllCaps(false);
        okBtn.setTextSize(16);
        okBtn.setTextColor(Color.parseColor("#111111"));
        okBtn.setText("完成");
        okBtn.setEnabled(false);
        okBtn.setAlpha(0.45f);
        GradientDrawable obg = new GradientDrawable();
        obg.setColor(Color.parseColor("#FFD479"));
        obg.setCornerRadius(dp(20));
        okBtn.setBackground(obg);
        okBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                List<Store.Item> out = new ArrayList<>();
                for (Entry e : all) {
                    if (!picked.contains(e.pkg)) continue;
                    Store.Item it = new Store.Item();
                    it.pkg = e.pkg;
                    it.label = e.label;
                    it.limitMin = 30;
                    it.goal = "";
                    out.add(it);
                }
                if (cb != null) cb.onPicked(out);
                dismiss();                      // 明确关闭
            }
        });
        foot.addView(okBtn, new LinearLayout.LayoutParams(dp(120), dp(44)));

        setContentView(root);

        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout((int) (ctx.getResources().getDisplayMetrics().widthPixels * 0.92),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.CENTER);
        }

        render("");
    }

    private void render(String key) {
        currentKey = key;
        listBox.removeAllViews();
        int shown = 0;
        for (final Entry e : all) {
            if (!key.isEmpty() && !e.label.toLowerCase(Locale.ROOT).contains(key)) continue;
            shown++;
            listBox.addView(row(e));
        }
        if (shown == 0) {
            TextView empty = new TextView(ctx);
            empty.setText("没有匹配的应用");
            empty.setTextColor(Color.parseColor("#5A6472"));
            empty.setTextSize(14);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(30), 0, dp(30));
            listBox.addView(empty);
        }
    }

    private View row(final Entry e) {
        final boolean on = picked.contains(e.pkg);

        LinearLayout r = new LinearLayout(ctx);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable rbg = new GradientDrawable();
        rbg.setColor(Color.parseColor(on ? "#2B2A22" : "#1A1E26"));
        rbg.setCornerRadius(dp(14));
        if (on) rbg.setStroke(dp(1), Color.parseColor("#FFD479"));
        r.setBackground(rbg);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(6);
        r.setLayoutParams(rlp);

        ImageView icon = new ImageView(ctx);
        if (e.icon != null) icon.setImageDrawable(e.icon);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(34), dp(34));
        ilp.rightMargin = dp(12);
        r.addView(icon, ilp);

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(ctx);
        name.setText(e.label);
        name.setTextColor(Color.WHITE);
        name.setTextSize(15);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(name);

        TextView pkg = new TextView(ctx);
        pkg.setText(e.pkg);
        pkg.setTextColor(Color.parseColor("#4E5866"));
        pkg.setTextSize(10);
        pkg.setMaxLines(1);
        pkg.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(pkg);
        r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView check = new TextView(ctx);
        check.setText(on ? "✓" : "");
        check.setTextColor(Color.parseColor("#FFD479"));
        check.setTextSize(18);
        check.setTypeface(Typeface.DEFAULT_BOLD);
        check.setGravity(Gravity.CENTER);
        r.addView(check, new LinearLayout.LayoutParams(dp(28), dp(28)));

        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (picked.contains(e.pkg)) picked.remove(e.pkg);
                else picked.add(e.pkg);
                refreshCount();
                render(currentKey);
            }
        });
        return r;
    }

    private String currentKey = "";

    private void refreshCount() {
        countView.setText("已选 " + picked.size() + " 个");
        boolean ok = !picked.isEmpty();
        okBtn.setEnabled(ok);
        okBtn.setAlpha(ok ? 1f : 0.45f);
    }

    private int dp(int v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }
}
