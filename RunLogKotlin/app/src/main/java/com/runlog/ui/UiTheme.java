package com.runlog.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Unified RunLog v2.0 visual design system.
 */
public final class UiTheme {
    public static final int TOPBAR_BG = 0xFF0F2933;
    public static final int BG_PAGE = 0xFFF3F6FA;
    public static final int SURFACE = 0xFFFFFFFF;
    public static final int SOFT = 0xFFF8FAFC;
    public static final int BORDER = 0xFFDCE4EE;

    public static final int INK = 0xFF132238;
    public static final int INK_MUTED = 0xFF5D7088;

    public static final int PRIMARY = 0xFF2563EB;
    public static final int PRIMARY_SOFT = 0xFFEFF6FF;
    public static final int PRIMARY_DEEP = 0xFF1E40AF;

    public static final int TEAL = 0xFF0D9488;
    public static final int TEAL_SOFT = 0xFFE6FFFA;
    public static final int TEAL_DEEP = 0xFF115E59;

    public static final int AMBER = 0xFFD97706;
    public static final int AMBER_SOFT = 0xFFFEF3C7;
    public static final int AMBER_DEEP = 0xFF92400E;

    public static final int DANGER = 0xFFDC2626;
    public static final int DANGER_SOFT = 0xFFFEE2E2;
    public static final int DANGER_DEEP = 0xFF991B1B;

    public static final int TERM_BG = 0xFF0F172A;
    public static final int TERM_BORDER = 0xFF1E293B;
    public static final int TERM_FG = 0xFF86EFAC;

    private UiTheme() {
    }

    public static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable rounded(Context ctx, int fill, int stroke, int strokeDp, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(ctx, radiusDp));
        if (stroke != 0 && strokeDp > 0) {
            d.setStroke(dp(ctx, strokeDp), stroke);
        }
        return d;
    }

    public static LinearLayout card(Context ctx) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(ctx, 14), dp(ctx, 14), dp(ctx, 14), dp(ctx, 14));
        box.setBackground(rounded(ctx, SURFACE, BORDER, 1, 12));
        box.setElevation(dp(ctx, 2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(ctx, 5), 0, dp(ctx, 7));
        box.setLayoutParams(lp);
        return box;
    }

    public static LinearLayout sectionHeader(Context ctx, String title, String subtitle, String badgeText, int badgeBg, int badgeFg) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 0, 0, dp(ctx, 8));

        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.VERTICAL);
        TextView tv = new TextView(ctx);
        tv.setText(title);
        tv.setTextSize(16);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(INK);
        left.addView(tv);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = new TextView(ctx);
            sub.setText(subtitle);
            sub.setTextSize(11);
            sub.setTextColor(INK_MUTED);
            left.addView(sub);
        }
        row.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        if (badgeText != null && !badgeText.isEmpty()) {
            row.addView(badge(ctx, badgeText, badgeBg, badgeFg));
        }
        return row;
    }

    public static TextView badge(Context ctx, String text, int bg, int fg) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(fg);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4));
        tv.setBackground(rounded(ctx, bg, 0, 0, 8));
        return tv;
    }

    public static TextView label(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(INK_MUTED);
        return tv;
    }

    public static TextView bodyText(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTextColor(INK_MUTED);
        return tv;
    }

    public static TextView strongText(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(14);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(INK);
        return tv;
    }

    public static Button primaryBtn(Context ctx, String text, View.OnClickListener listener) {
        return styledBtn(ctx, text, PRIMARY, 0xFFFFFFFF, listener);
    }

    public static Button tealBtn(Context ctx, String text, View.OnClickListener listener) {
        return styledBtn(ctx, text, TEAL, 0xFFFFFFFF, listener);
    }

    public static Button secondaryBtn(Context ctx, String text, View.OnClickListener listener) {
        return styledBtn(ctx, text, PRIMARY_SOFT, PRIMARY_DEEP, listener);
    }

    public static Button neutralBtn(Context ctx, String text, View.OnClickListener listener) {
        return styledBtn(ctx, text, 0xFFEFF3F8, INK, listener);
    }

    public static Button dangerBtn(Context ctx, String text, View.OnClickListener listener) {
        return styledBtn(ctx, text, DANGER, 0xFFFFFFFF, listener);
    }

    public static Button styledBtn(Context ctx, String text, int bg, int fg, View.OnClickListener listener) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(fg);
        b.setBackground(rounded(ctx, bg, 0, 0, 10));
        b.setMinimumHeight(dp(ctx, 42));
        b.setMinHeight(dp(ctx, 42));
        b.setPadding(dp(ctx, 12), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6));
        b.setOnClickListener(listener);
        return b;
    }

    public static TextView chip(Context ctx, String text, boolean active, View.OnClickListener listener) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6));
        tv.setTextColor(active ? 0xFFFFFFFF : INK_MUTED);
        tv.setBackground(rounded(ctx, active ? PRIMARY : SOFT, active ? PRIMARY : BORDER, 1, 8));
        tv.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(0, 0, dp(ctx, 6), 0);
        tv.setLayoutParams(lp);
        return tv;
    }

    public static GridLayout statGrid(Context ctx, int cols) {
        GridLayout grid = new GridLayout(ctx);
        grid.setColumnCount(cols);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(ctx, 4), 0, dp(ctx, 4));
        grid.setLayoutParams(lp);
        return grid;
    }

    public static LinearLayout statCell(Context ctx, String labelText, String valueText) {
        LinearLayout cell = new LinearLayout(ctx);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8));
        cell.setBackground(rounded(ctx, SOFT, BORDER, 1, 9));
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = 0;
        lp.height = -2;
        lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
        lp.setMargins(dp(ctx, 3), dp(ctx, 3), dp(ctx, 3), dp(ctx, 3));
        cell.setLayoutParams(lp);
        cell.addView(label(ctx, labelText));
        TextView val = strongText(ctx, valueText);
        val.setTextSize(14);
        cell.addView(val);
        return cell;
    }

    public static LinearLayout banner(Context ctx, String title, String body, int bg, int fg, int borderColor) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        box.setBackground(rounded(ctx, bg, borderColor, 1, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(ctx, 4), 0, dp(ctx, 6));
        box.setLayoutParams(lp);

        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextSize(13);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(fg);
        box.addView(t);

        if (body != null && !body.isEmpty()) {
            TextView b = new TextView(ctx);
            b.setText(body);
            b.setTextSize(12);
            b.setTextColor(fg);
            b.setPadding(0, dp(ctx, 3), 0, 0);
            box.addView(b);
        }
        return box;
    }

    public static LinearLayout kvRow(Context ctx, String key, String value) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(ctx, 5), 0, dp(ctx, 5));
        TextView k = label(ctx, key);
        TextView v = strongText(ctx, value);
        v.setTextSize(13);
        row.addView(k, new LinearLayout.LayoutParams(dp(ctx, 96), -2));
        row.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
        return row;
    }

    public static EditText styledInput(Context ctx, String hint, String value, int inputType) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setText(value == null ? "" : value);
        et.setSingleLine(true);
        et.setInputType(inputType);
        et.setTextSize(13);
        et.setTextColor(INK);
        et.setHintTextColor(0xFF94A3B8);
        et.setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8));
        et.setBackground(rounded(ctx, SOFT, BORDER, 1, 8));
        return et;
    }

    public static EditText numberInput(Context ctx, String hint, String value, boolean decimal) {
        int type = InputType.TYPE_CLASS_NUMBER | (decimal ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0);
        return styledInput(ctx, hint, value, type);
    }

    public interface SwitchListener {
        void onChanged(boolean checked);
    }

    public static LinearLayout switchRow(Context ctx, String title, String subtitle, boolean checked, SwitchListener listener) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(ctx, 6), 0, dp(ctx, 6));

        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.VERTICAL);
        TextView t = strongText(ctx, title);
        t.setTextSize(13);
        left.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = bodyText(ctx, subtitle);
            s.setTextSize(11);
            left.addView(s);
        }
        row.addView(left, new LinearLayout.LayoutParams(0, -2, 1));

        Switch sw = new Switch(ctx);
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener((btn, isChecked) -> {
            if (listener != null) listener.onChanged(isChecked);
        });
        row.addView(sw);
        return row;
    }
}
