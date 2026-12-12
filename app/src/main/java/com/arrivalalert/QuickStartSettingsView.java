package com.arrivalalert;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.QuickStartWindow;
import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RoutePath;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

final class QuickStartSettingsView {
    private final Activity activity;
    private final QuickStartStore store;
    private final LineStore lines;
    private final String routeId;
    private final LinearLayout list;
    private AlertDialog editor;
    private AlertDialog message;
    private TimePickerDialog picker;
    private String draftId;
    private String draftRouteId;
    private int draftStart;
    private int draftEnd;
    private CheckBox enabled;
    private Button start;
    private Button end;
    private Button route;
    private TextView range;
    private TextView error;
    private boolean pickingStart;
    private boolean choosingRoute;

    QuickStartSettingsView(Activity activity, LinearLayout content, QuickStartStore store,
            LineStore lines, String routeId, Bundle restored) {
        this.activity = activity;
        this.store = store;
        this.lines = lines;
        this.routeId = routeId;
        RoutePath selectedRoute = lines.findRoute(routeId);
        if (selectedRoute != null) {
            content.addView(Ui.text(activity, selectedRoute.name(), 21, Ui.INK, true));
            Ui.space(content, 8);
        }
        content.addView(Ui.text(activity, "每个时间段绑定一条线路。在时段内打开应用，会直接显示对应线路，询问是否开始监测。每天重复，使用手机的本地时间。",
                16, Ui.MUTED, false));
        Ui.space(content, 8);
        content.addView(Ui.text(activity, "每次打开只提示一次；已有监测时不弹出，留在应用内不会到点自动弹出。",
                14, Ui.MUTED, false));
        Ui.space(content, 16);
        String problem = store.problem();
        if (problem == null) problem = lines.problem();
        if (problem != null) {
            content.addView(Ui.text(activity, problem, 16, Ui.ALERT, false));
            list = null;
            return;
        }
        content.addView(Ui.button(activity, "＋ 添加时间段", true, () -> edit(null, null)), Ui.MATCH, Ui.WRAP);
        Ui.space(content, 12);
        list = Ui.column(activity);
        content.addView(list, Ui.MATCH, Ui.WRAP);
        refresh();
        if (restored != null && restored.getBoolean("editor_open")) edit(null, restored);
    }

    private void refresh() {
        list.removeAllViews();
        List<QuickStartWindow> windows = store.windows();
        boolean hasWindows = false;
        for (QuickStartWindow window : windows) {
            if (routeId == null || routeId.equals(window.routeId())) hasWindows = true;
        }
        if (!hasWindows) {
            LinearLayout card = Ui.card(activity);
            card.addView(Ui.text(activity, "尚未添加时间段", 20, Ui.INK, true));
            Ui.space(card, 6);
            card.addView(Ui.text(activity, "例如为上班线路添加 07:30–09:30，出发时打开应用即可确认开始监测。",
                    15, Ui.MUTED, false));
            list.addView(card, Ui.MATCH, Ui.WRAP);
            return;
        }
        for (QuickStartWindow window : windows) {
            if (routeId != null && !routeId.equals(window.routeId())) continue;
            LinearLayout card = Ui.card(activity);
            card.addView(Ui.text(activity, "每天 " + range(window.startMinute(), window.endMinute()),
                    21, Ui.INK, true));
            RoutePath boundRoute = lines.findRoute(window.routeId());
            card.addView(Ui.text(activity, boundRoute == null
                    ? window.routeId() == null ? "未绑定线路，请编辑后选择线路" : "绑定的线路已删除，请重新选择"
                    : routeLabel(boundRoute), 16, boundRoute == null ? Ui.ALERT : Ui.INK, false));
            CheckBox toggle = new CheckBox(activity);
            toggle.setText("启用此时段");
            toggle.setTextColor(Ui.INK);
            toggle.setTextSize(16);
            toggle.setMinHeight(Ui.dp(activity, 48));
            toggle.setChecked(window.enabled());
            toggle.setEnabled(boundRoute != null);
            toggle.setOnCheckedChangeListener((button, checked) -> {
                try {
                    store.save(window.withEnabled(checked));
                    refresh();
                } catch (IllegalArgumentException | IllegalStateException e) {
                    showError(e);
                    refresh();
                }
            });
            card.addView(toggle, Ui.MATCH, Ui.WRAP);
            Ui.space(card, 4);
            Ui.pairedButtons(card, Ui.button(activity, "编辑时段与线路", false, () -> edit(window, null)),
                    Ui.button(activity, "删除", false, () -> confirmDelete(window)));
            list.addView(card, Ui.MATCH, Ui.WRAP);
            Ui.space(list, 12);
        }
    }

    private void edit(QuickStartWindow window, Bundle restored) {
        draftId = window == null ? UUID.randomUUID().toString() : window.id();
        draftRouteId = window == null ? routeId : window.routeId();
        draftStart = window == null ? 7 * 60 + 30 : window.startMinute();
        draftEnd = window == null ? 9 * 60 + 30 : window.endMinute();
        boolean draftEnabled = window == null || window.enabled();
        if (restored != null) {
            draftId = restored.getString("id", draftId);
            draftRouteId = restored.getString("route_id", draftRouteId);
            draftStart = restored.getInt("start", draftStart);
            draftEnd = restored.getInt("end", draftEnd);
            draftEnabled = restored.getBoolean("enabled", draftEnabled);
        }
        LinearLayout body = Ui.column(activity);
        int padding = Ui.dp(activity, 20);
        body.setPadding(padding, Ui.dp(activity, 8), padding, Ui.dp(activity, 4));
        route = Ui.button(activity, "", false, this::chooseRoute);
        body.addView(route, Ui.MATCH, Ui.WRAP);
        Ui.space(body, 8);
        start = Ui.button(activity, "", false, () -> chooseTime(true, null));
        end = Ui.button(activity, "", false, () -> chooseTime(false, null));
        body.addView(start, Ui.MATCH, Ui.WRAP);
        Ui.space(body, 8);
        body.addView(end, Ui.MATCH, Ui.WRAP);
        Ui.space(body, 10);
        range = Ui.text(activity, "", 15, Ui.MUTED, false);
        body.addView(range, Ui.MATCH, Ui.WRAP);
        enabled = new CheckBox(activity);
        enabled.setText("启用此时段");
        enabled.setTextColor(Ui.INK);
        enabled.setMinHeight(Ui.dp(activity, 48));
        enabled.setChecked(draftEnabled);
        body.addView(enabled, Ui.MATCH, Ui.WRAP);
        error = Ui.text(activity, "", 14, Ui.ALERT, false);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(error, Ui.MATCH, Ui.WRAP);
        updateRoute();
        updateTimes();
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(body, Ui.MATCH, Ui.WRAP);
        editor = new AlertDialog.Builder(activity).setTitle(window == null && restored == null ? "添加时间段" : "设置时间段")
                .setView(scroll).setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        editor.setOnDismissListener(dialog -> {
            if (picker != null) picker.dismiss();
            if (choosingRoute && message != null) message.dismiss();
            editor = null;
        });
        editor.setOnShowListener(dialog -> editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                if (lines.findRoute(draftRouteId) == null) {
                    throw new IllegalArgumentException("请先选择要绑定的线路。");
                }
                store.save(new QuickStartWindow(draftId, draftRouteId, draftStart, draftEnd, enabled.isChecked()));
                editor.dismiss();
                refresh();
            } catch (IllegalArgumentException | IllegalStateException e) {
                error.setText(e.getMessage());
            }
        }));
        editor.show();
        if (restored != null && restored.containsKey("picker")) {
            chooseTime(restored.getBoolean("picking_start"), restored.getBundle("picker"));
        } else if (restored != null && restored.getBoolean("choosing_route")) {
            chooseRoute();
        }
    }

    private void chooseRoute() {
        List<RoutePath> routes = lines.routes();
        if (routes.isEmpty()) {
            showMessage(new AlertDialog.Builder(activity).setTitle("还没有可绑定的线路")
                    .setMessage("请先到「我的线路」保存一条线路，再为它设置快捷开始时段。")
                    .setPositiveButton("知道了", null).create());
            return;
        }
        String[] labels = new String[routes.size()];
        int selected = -1;
        for (int i = 0; i < routes.size(); i++) {
            labels[i] = routeLabel(routes.get(i));
            if (routes.get(i).id().equals(draftRouteId)) selected = i;
        }
        showMessage(new AlertDialog.Builder(activity).setTitle("选择绑定线路")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    draftRouteId = routes.get(which).id();
                    updateRoute();
                    error.setText("");
                    dialog.dismiss();
                }).setNegativeButton("取消", null).create());
        choosingRoute = true;
    }

    private void updateRoute() {
        RoutePath selected = lines.findRoute(draftRouteId);
        route.setText(selected == null ? "选择绑定线路" : "绑定线路：" + routeLabel(selected));
    }

    private String routeLabel(RoutePath route) {
        RouteMap map = lines.findMap(route.mapId());
        if (map == null) return route.name();
        MetroLine line = route.toLine(map);
        return route.name() + "\n" + line.stationLabel(0) + " → " + line.stationLabel(line.stationCount() - 1);
    }

    private void chooseTime(boolean fromStart, Bundle restored) {
        pickingStart = fromStart;
        int value = fromStart ? draftStart : draftEnd;
        picker = new TimePickerDialog(activity, (view, hour, minute) -> {
            if (fromStart) draftStart = hour * 60 + minute;
            else draftEnd = hour * 60 + minute;
            updateTimes();
        }, value / 60, value % 60, true);
        picker.setTitle(fromStart ? "开始时间" : "结束时间");
        if (restored != null) picker.onRestoreInstanceState(restored);
        picker.setOnDismissListener(dialog -> picker = null);
        picker.show();
    }

    private void updateTimes() {
        start.setText(activity.getString(R.string.quick_start_time_start, time(draftStart)));
        end.setText(activity.getString(R.string.quick_start_time_end, time(draftEnd)));
        range.setText(activity.getString(R.string.quick_start_time_range, range(draftStart, draftEnd)));
        error.setText(draftStart == draftEnd ? "开始和结束时间不能相同。" : "");
    }

    private void confirmDelete(QuickStartWindow window) {
        showMessage(new AlertDialog.Builder(activity).setTitle("删除时间段")
                .setMessage("删除每天 " + range(window.startMinute(), window.endMinute()) + " 的快捷开始提示？")
                .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) -> {
                    try {
                        store.delete(window.id());
                        refresh();
                    } catch (IllegalArgumentException | IllegalStateException e) {
                        showError(e);
                    }
                }).create());
    }

    private void showError(RuntimeException error) {
        showMessage(new AlertDialog.Builder(activity).setTitle("无法保存更改")
                .setMessage(error.getMessage()).setPositiveButton("知道了", null).create());
    }

    private void showMessage(AlertDialog dialog) {
        if (message != null) message.dismiss();
        message = dialog;
        dialog.setOnDismissListener(closed -> {
            if (message == dialog) {
                message = null;
                choosingRoute = false;
            }
        });
        dialog.show();
    }

    Bundle saveDraft() {
        Bundle state = new Bundle();
        if (editor != null) {
            state.putBoolean("editor_open", true);
            state.putString("id", draftId);
            state.putString("route_id", draftRouteId);
            state.putInt("start", draftStart);
            state.putInt("end", draftEnd);
            state.putBoolean("enabled", enabled.isChecked());
            state.putBoolean("choosing_route", choosingRoute);
            if (picker != null) {
                state.putBoolean("picking_start", pickingStart);
                state.putBundle("picker", picker.onSaveInstanceState());
            }
        }
        return state;
    }

    void close() {
        if (picker != null) picker.dismiss();
        if (editor != null) editor.dismiss();
        if (message != null) message.dismiss();
    }

    private static String range(int start, int end) {
        return time(start) + "–" + (end < start ? "次日 " : "") + time(end);
    }

    private static String time(int minute) {
        return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60);
    }
}
