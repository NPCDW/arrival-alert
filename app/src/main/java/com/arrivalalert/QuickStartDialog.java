package com.arrivalalert;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.Configuration;
import android.graphics.drawable.InsetDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;

import com.arrivalalert.core.RidePlan;

import java.util.List;
import java.util.function.Consumer;

final class QuickStartDialog extends Dialog {
    private final Button start;
    private String selectedRouteId;
    private RadioButton selectedButton;

    QuickStartDialog(Activity activity, List<RidePlan> plans, String restoredRouteId, Consumer<String> onStart) {
        super(activity);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setCanceledOnTouchOutside(true);
        Configuration screen = activity.getResources().getConfiguration();
        boolean wide = screen.screenHeightDp < 500 && screen.screenWidthDp >= 500;
        int width = Ui.dp(activity, Math.min(screen.screenWidthDp - 32, 520));
        LinearLayout panel = Ui.column(activity);
        int padding = Ui.dp(activity, 16);
        int vertical = wide ? Ui.dp(activity, 10) : padding;
        panel.setPadding(padding, vertical, padding, vertical);
        boolean multiple = plans.size() > 1;
        panel.addView(Ui.badge(activity, multiple ? "快捷开始 · 请选择线路" : "快捷开始", Ui.ACCENT, Ui.MINT),
                Ui.WRAP, Ui.WRAP);
        Ui.space(panel, 8);
        ScrollView scroll = new ScrollView(activity);
        LinearLayout routes = Ui.column(activity);
        scroll.addView(routes, Ui.MATCH, Ui.WRAP);
        panel.addView(scroll, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP, 1));

        start = Ui.button(activity, "开始监测", true, () -> {
            if (selectedRouteId == null) return;
            dismiss();
            onStart.accept(selectedRouteId);
        });
        start.setTextSize(17);
        start.setEnabled(false);
        Ui.space(panel, wide ? 8 : 14);
        Button skip = Ui.button(activity, "暂不检测", false, this::cancel);
        int buttonWidth = (width - 2 * padding - Ui.dp(activity, 8)) / 2;
        if (start.getPaint().measureText(start.getText().toString()) + start.getPaddingLeft()
                + start.getPaddingRight() > buttonWidth) {
            panel.addView(start, Ui.MATCH, Ui.WRAP);
            Ui.space(panel, 8);
            panel.addView(skip, Ui.MATCH, Ui.WRAP);
        } else {
            Ui.pairedButtons(panel, skip, start);
        }

        int selected = QuickStartChoices.initialSelection(plans, restoredRouteId);
        int height = wide ? Math.max(160, screen.screenHeightDp - 160)
                : Math.max(180, Math.min(multiple ? 204 : 320, screen.screenHeightDp * 2 / 5));
        for (int index = 0; index < plans.size(); index++) {
            RidePlan plan = plans.get(index);
            if (index > 0) Ui.space(routes, 10);
            LinearLayout card = routeCard(activity, plan, multiple, wide, height, index == selected);
            routes.addView(card, Ui.MATCH, Ui.WRAP);
            if (index > 0 && index == selected) scroll.post(() -> scroll.scrollTo(0, card.getTop()));
        }
        setContentView(panel);
        Window window = getWindow();
        int inset = Ui.dp(activity, 12);
        window.setBackgroundDrawable(new InsetDrawable(Ui.round(activity, Ui.WHITE, 20, 0), 0, inset, 0, inset));
        window.setLayout(width, Ui.WRAP);
    }

    private LinearLayout routeCard(Activity activity, RidePlan plan, boolean multiple, boolean wide,
            int height, boolean selected) {
        LinearLayout card = wide ? Ui.row(activity) : Ui.column(activity);
        LinearLayout heading = Ui.column(activity);
        String endpoints = plan.line().stationLabel(plan.origin()) + " → " + plan.line().stationLabel(plan.target());
        heading.addView(Ui.text(activity, plan.route().name(), 21, Ui.INK, true));
        heading.addView(Ui.text(activity, endpoints, 14, Ui.MUTED, false));
        RouteMapView preview = new RouteMapView(activity, plan.map());
        preview.setRoute(plan.route());
        RadioButton selector = null;
        LinearLayout header = Ui.row(activity);
        header.addView(heading, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        if (multiple) {
            int padding = Ui.dp(activity, wide ? 8 : 12);
            card.setPadding(padding, padding, padding, padding);
            card.setBackground(Ui.round(activity, Ui.WHITE, 16, Ui.BORDER));
            preview.setEnabled(false);
            card.setContentDescription(plan.route().name() + "，" + endpoints);
            card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            preview.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            header.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            selector = new RadioButton(activity);
            selector.setClickable(false);
            selector.setFocusable(false);
            selector.setOnCheckedChangeListener((button, checked) -> {
                card.setSelected(checked);
                card.setBackground(Ui.round(activity, checked ? Ui.MINT : Ui.WHITE, 16, checked ? Ui.ACCENT : Ui.BORDER));
            });
            header.addView(selector, Ui.WRAP, Ui.WRAP);
        }
        if (wide) {
            LinearLayout.LayoutParams labels = new LinearLayout.LayoutParams(0, Ui.WRAP, 2);
            labels.setMarginEnd(Ui.dp(activity, 12));
            card.addView(header, labels);
            card.addView(preview, new LinearLayout.LayoutParams(0, Ui.dp(activity, height), 3));
        } else {
            card.addView(header, Ui.MATCH, Ui.WRAP);
            Ui.space(card, 10);
            card.addView(preview, Ui.MATCH, Ui.dp(activity, height));
        }
        RadioButton indicator = selector;
        if (multiple) card.setOnClickListener(view -> select(plan.route().id(), indicator));
        if (selected) select(plan.route().id(), indicator);
        return card;
    }

    private void select(String routeId, RadioButton selector) {
        if (selectedButton != null) selectedButton.setChecked(false);
        selectedButton = selector;
        if (selectedButton != null) selectedButton.setChecked(true);
        selectedRouteId = routeId;
        start.setEnabled(true);
    }

    String selectedRouteId() {
        return selectedRouteId;
    }
}
