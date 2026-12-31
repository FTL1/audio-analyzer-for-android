package org.woheller69.audio_analyzer_for_android;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Dark instrument widgets shared by the v3 screens. */
final class Ui {
    static final int BG = 0xFF030404;
    static final int SURFACE = 0xFF101315;
    static final int LINE = 0xFF2C3338;
    static final int TEXT = 0xFFF4F6F7;
    static final int MUTED = 0xFFBCC5CB;
    static final int DIM = 0xFF9AA4AB;
    static final int ACCENT = 0xFFDCEFF6;
    static final int AMBER = 0xFFF2C66D;
    static final int GREEN = 0xFF7FDCAE;
    static final int RED = 0xFFFF7A70;

    private Ui() {}

    static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable box(int fill, int stroke, int radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(dp(c, 1), stroke);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    static TextView text(Context c, String s, int sp, int color, boolean mono) {
        TextView v = new TextView(c);
        v.setText(s);
        v.setTextSize(sp);
        v.setTextColor(color);
        if (mono) v.setTypeface(Typeface.MONOSPACE);
        v.setPadding(dp(c, 4), dp(c, 3), dp(c, 4), dp(c, 3));
        return v;
    }

    static TextView label(Context c, String s) {
        TextView v = text(c, s, 11, DIM, false);
        v.setLetterSpacing(0.04f);
        return v;
    }

    static LinearLayout card(Context c) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(box(SURFACE, 0xFF23292D, 14, c));
        int p = dp(c, 10);
        card.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 8);
        card.setLayoutParams(lp);
        return card;
    }

    static Button button(Context c, String label, boolean primary) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(primary ? 0xFF071014 : TEXT);
        b.setBackground(box(primary ? ACCENT : 0xFF161B1E, primary ? ACCENT : 0xFF4A555B, 18, c));
        b.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        b.setClickable(true);
        b.setFocusable(true);
        b.setMinHeight(dp(c, 48));
        b.setContentDescription(label);
        return b;
    }

    static Button chip(Context c, String title, String sub, boolean on) {
        Button b = button(c, title + "\n" + sub, on);
        b.setTextSize(12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        lp.rightMargin = dp(c, 6);
        b.setLayoutParams(lp);
        return b;
    }

    static TextView badge(Context c, String s, boolean target) {
        TextView v = text(c, s, 11, target ? 0xFF071014 : TEXT, false);
        v.setBackground(box(target ? ACCENT : 0xFF24282B, target ? ACCENT : 0xFF50585E, 6, c));
        v.setGravity(Gravity.CENTER);
        return v;
    }
}
