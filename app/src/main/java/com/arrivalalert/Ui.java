package com.arrivalalert;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Ui {
    static final int INK = 0xff152e29;
    static final int MUTED = 0xff506661;
    static final int ACCENT = 0xff00634f;
    static final int PAPER = 0xfff2f6f4;
    static final int WHITE = 0xffffffff;
    static final int BORDER = 0xffd5e3dd;
    static final int MINT = 0xffe1f5eb;
    static final int HERO = 0xff103b34;
    static final int HERO_TEXT = 0xffbce4d7;
    static final int ALERT = 0xff79430a;
    static final int ALERT_BG = 0xfffff3dc;
    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private Ui() {}

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static LinearLayout column(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    static LinearLayout row(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    static TextView text(Context context, CharSequence value, float size, int color, boolean bold) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        text.setLineSpacing(dp(context, 2), 1f);
        return text;
    }

    static TextView badge(Context context, String value, int foreground, int background) {
        TextView text = text(context, value, 12, foreground, true);
        text.setBackground(round(context, background, 20, 0));
        text.setPadding(dp(context, 10), dp(context, 4), dp(context, 10), dp(context, 4));
        return text;
    }

    static Button button(Context context, String label, boolean primary, Runnable action) {
        Button button = new Button(context);
        button.setText(label);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setLetterSpacing(0);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setMinHeight(dp(context, 48));
        button.setMinimumHeight(dp(context, 48));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setGravity(Gravity.CENTER);
        button.setBackgroundTintList(null);
        button.setStateListAnimator(null);
        button.setTextColor(new ColorStateList(new int[][] {{-android.R.attr.state_enabled}, {}},
                new int[] {MUTED, primary ? WHITE : ACCENT}));
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] {-android.R.attr.state_enabled}, round(context, PAPER, 14, BORDER));
        states.addState(new int[0], new RippleDrawable(ColorStateList.valueOf(primary ? 0x33ffffff : 0x2200634f),
                round(context, primary ? ACCENT : WHITE, 14, primary ? 0 : BORDER), null));
        button.setBackground(states);
        button.setPadding(dp(context, 14), dp(context, 6), dp(context, 14), dp(context, 6));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    static EditText field(Context context, String value, String hint, int inputType, int maxLength) {
        EditText field = new EditText(context);
        field.setTextSize(16);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setInputType(inputType);
        field.setSingleLine(true);
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(maxLength)});
        field.setHint(hint);
        field.setText(value);
        field.setBackground(round(context, PAPER, 12, BORDER));
        field.setMinHeight(dp(context, 48));
        field.setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8));
        return field;
    }

    static void space(LinearLayout layout, int height) {
        layout.addView(new View(layout.getContext()), MATCH, dp(layout.getContext(), height));
    }

    static LinearLayout card(Context context) {
        LinearLayout layout = column(context);
        layout.setBackground(round(context, WHITE, 20, BORDER));
        int padding = dp(context, 16);
        layout.setPadding(padding, padding, padding, padding);
        return layout;
    }

    static GradientDrawable round(Context context, int fill, int radiusDp, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(context, radiusDp));
        if (strokeColor != 0) drawable.setStroke(dp(context, 1), strokeColor);
        return drawable;
    }

    static void pairedButtons(LinearLayout parent, Button first, Button second) {
        Context context = parent.getContext();
        LinearLayout pair = row(context);
        pair.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams leading = new LinearLayout.LayoutParams(0, WRAP, 1);
        leading.setMarginEnd(dp(context, 8));
        pair.addView(first, leading);
        pair.addView(second, new LinearLayout.LayoutParams(0, WRAP, 1));
        parent.addView(pair, MATCH, WRAP);
    }
}
