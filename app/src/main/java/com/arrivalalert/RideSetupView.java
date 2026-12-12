package com.arrivalalert;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.RidePlan;
import com.arrivalalert.core.RidePlan.Direction;
import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RoutePath;

final class RideSetupView {
    static final class Draft {
        final String lineId;
        int origin;
        Direction direction = Direction.FORWARD;
        int target = -1;

        Draft(String lineId) {
            this.lineId = lineId;
        }
    }

    interface Actions {
        void start(RidePlan plan);
        void nameStation(int index, String name);
        void editLine();
    }

    private final Activity activity;
    private final MetroLine line;
    private final RouteMap map;
    private final RoutePath route;
    private final RouteMapView mapView;
    private final Draft draft;
    private final Actions actions;
    private final Button originButton;
    private final Button directionButton;
    private final Button targetButton;
    private final Button nameButton;
    private final Button startButton;
    private final TextView preview;
    private final TextView note;
    private RidePlan plan;
    private boolean sensorAvailable = true;

    RideSetupView(Activity activity, LinearLayout content, RouteMap map, RoutePath path, Draft draft, Actions actions) {
        this.activity = activity;
        this.map = map;
        this.route = path;
        this.line = path.toLine(map);
        this.draft = draft;
        this.actions = actions;
        draft.origin = Math.max(0, Math.min(draft.origin, line.stationCount() - 1));

        LinearLayout route = Ui.card(activity);
        TextView lineBadge = Ui.badge(activity, "已选线路 · " + line.stationCount() + " 个地点", Ui.ACCENT, Ui.MINT);
        route.addView(lineBadge, Ui.WRAP, Ui.WRAP);
        Ui.space(route, 6);
        route.addView(Ui.text(activity, line.name(), 24, Ui.INK, true));
        route.addView(Ui.text(activity, "来源线路图 · " + map.name(), 14, Ui.MUTED, false));
        Ui.space(route, 14);
        originButton = addChoice(route, "起始站", this::chooseOrigin);
        Ui.space(route, 12);
        directionButton = addChoice(route, "运行方向", this::chooseDirection);
        Ui.space(route, 12);
        targetButton = addChoice(route, "提醒站", this::chooseTarget);
        note = Ui.text(activity, "", 14, Ui.ALERT, false);
        LinearLayout.LayoutParams noteLayout = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        noteLayout.topMargin = Ui.dp(activity, 8);
        route.addView(note, noteLayout);
        nameButton = Ui.button(activity, "填写提醒站名称", false, this::nameTarget);
        LinearLayout.LayoutParams nameLayout = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        nameLayout.topMargin = Ui.dp(activity, 8);
        route.addView(nameButton, nameLayout);
        content.addView(route, Ui.MATCH, Ui.WRAP);

        Ui.space(content, 12);
        LinearLayout overview = Ui.card(activity);
        overview.addView(Ui.text(activity, "行程概览", 17, Ui.INK, true));
        Ui.space(overview, 4);
        preview = Ui.text(activity, "", 15, Ui.MUTED, false);
        overview.addView(preview);
        Ui.space(overview, 10);
        overview.addView(Ui.button(activity, "编辑线路", false, actions::editLine), Ui.MATCH, Ui.WRAP);
        content.addView(overview, Ui.MATCH, Ui.WRAP);
        mapView = RouteDiagramCard.add(activity, content, map, path);

        Ui.space(content, 16);
        startButton = Ui.button(activity, "开始离线监测", true, () -> {
            if (plan != null) actions.start(plan);
        });
        content.addView(startButton, Ui.MATCH, Ui.WRAP);
        Ui.space(content, 10);
        content.addView(Ui.text(activity, "候车或乘车时都能开始。已在车上时，可选最近经过的站作为起点。监测时尽量保持手机平稳。",
                14, Ui.MUTED, false));
        refresh();
    }

    void setSensorAvailable(boolean available) {
        sensorAvailable = available;
        refreshStart();
    }

    private Button addChoice(LinearLayout parent, String label, Runnable choose) {
        parent.addView(Ui.text(activity, label, 13, Ui.MUTED, true));
        Ui.space(parent, 4);
        Button button = Ui.button(activity, "", false, choose);
        parent.addView(button, Ui.MATCH, Ui.WRAP);
        return button;
    }

    private void chooseOrigin() {
        String[] stations = new String[line.stationCount()];
        for (int i = 0; i < stations.length; i++) stations[i] = RideText.indexedStation(line, i);
        new AlertDialog.Builder(activity).setTitle("选择起始站")
                .setSingleChoiceItems(stations, draft.origin, (dialog, which) -> {
                    draft.origin = which;
                    dialog.dismiss();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void chooseDirection() {
        String[] choices = {RideText.direction(line, Direction.FORWARD), RideText.direction(line, Direction.REVERSE)};
        new AlertDialog.Builder(activity).setTitle("选择列车运行方向")
                .setSingleChoiceItems(choices, draft.direction == Direction.FORWARD ? 0 : 1, (dialog, which) -> {
                    draft.direction = which == 0 ? Direction.FORWARD : Direction.REVERSE;
                    dialog.dismiss();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void chooseTarget() {
        int count = reachableCount();
        int step = draft.direction.step();
        String[] stations = new String[count];
        for (int i = 0; i < count; i++) {
            int index = draft.origin + (i + 1) * step;
            stations[i] = RideText.indexedStation(line, index)
                    + (line.stationName(index).isEmpty() ? " · 待命名" : "");
        }
        int selected = draft.target < 0 ? -1 : Math.abs(draft.target - draft.origin) - 1;
        new AlertDialog.Builder(activity).setTitle("选择提醒站")
                .setSingleChoiceItems(stations, selected, (dialog, which) -> {
                    draft.target = draft.origin + (which + 1) * step;
                    dialog.dismiss();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void nameTarget() {
        int index = draft.target;
        LinearLayout dialogContent = Ui.column(activity);
        int padding = Ui.dp(activity, 24);
        dialogContent.setPadding(padding, Ui.dp(activity, 12), padding, 0);
        EditText field = Ui.field(activity, "", "输入站名", InputType.TYPE_CLASS_TEXT, MetroLine.MAX_NAME_LENGTH);
        dialogContent.addView(field, Ui.MATCH, Ui.WRAP);
        Ui.space(dialogContent, 8);
        dialogContent.addView(Ui.text(activity, "名称会同步更新到来源线路图，以及使用此地点的其他线路。", 13, Ui.MUTED, false));
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("填写" + line.stationLabel(index) + "的站名")
                .setView(dialogContent)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存站名", null)
                .create();
        field.requestFocus();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String name = field.getText().toString();
            if (name.chars().allMatch(ch -> Character.isWhitespace(ch) || Character.isSpaceChar(ch))) {
                field.setError("提醒站名不能为空");
                return;
            }
            dialog.dismiss();
            actions.nameStation(index, name);
        });
    }

    private void refresh() {
        int count = reachableCount();
        if (draft.target >= line.stationCount() || (draft.target - draft.origin) * draft.direction.step() <= 0) {
            draft.target = -1;
        }
        boolean unnamed = draft.target >= 0 && line.stationName(draft.target).isEmpty();
        boolean valid = draft.target >= 0 && !unnamed;
        originButton.setText(RideText.indexedStation(line, draft.origin));
        directionButton.setText(RideText.direction(line, draft.direction));
        targetButton.setText(draft.target < 0 ? "选择提醒站" : RideText.indexedStation(line, draft.target));
        targetButton.setEnabled(count > 0);
        note.setText(count == 0 ? "起点已是这个方向的终点，请调整方向或起点。"
                : "提醒站必须有站名，其他站名可以留空。");
        note.setVisibility(count == 0 || unnamed ? View.VISIBLE : View.GONE);
        nameButton.setVisibility(unnamed ? View.VISIBLE : View.GONE);

        plan = valid ? new RidePlan(map, route, draft.origin, draft.direction, draft.target) : null;
        if (plan != null) mapView.setRide(plan, -1);
        else mapView.setRoute(route);
        if (plan == null) {
            preview.setText("选好提醒站后查看还要经过多少站。");
        } else {
            preview.setText(activity.getString(R.string.trip_stops_summary, line.stationLabel(draft.origin),
                    line.stationLabel(draft.target), plan.stopsBetween()));
        }
        refreshStart();
    }

    private void refreshStart() {
        startButton.setEnabled(plan != null && sensorAvailable);
    }

    private int reachableCount() {
        return draft.direction == Direction.FORWARD ? line.stationCount() - draft.origin - 1 : draft.origin;
    }
}
