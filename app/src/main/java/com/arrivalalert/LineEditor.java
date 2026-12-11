package com.arrivalalert;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewParent;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.ScrollView;
import android.widget.TextView;

import com.arrivalalert.core.MetroLine;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static com.arrivalalert.core.MetroLine.MAX_NAME_LENGTH;
import static com.arrivalalert.core.MetroLine.MAX_STATIONS;
import static com.arrivalalert.core.MetroLine.MIN_STATIONS;

final class LineEditor {
    interface Actions {
        void save(MetroLine line);
        void delete(String id);
        void cancel();
    }

    private static final int NAME_INPUT = InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_FLAG_CAP_WORDS;
    private static final int DRAFT_LAYOUT_VERSION = 1;

    private final Activity activity;
    private final MetroLine existing;
    private final Actions actions;
    private final Draft original;
    private final LinearLayout root;
    private final LinearLayout stationList;
    private final Button countButton;
    private final Field name;
    private final ArrayList<StationRow> rows = new ArrayList<>();
    private final TextView errorMessage;
    private Field invalidField;

    LineEditor(Activity activity, LinearLayout content, MetroLine existing, Bundle restored,
               Actions actions) {
        this.activity = activity;
        this.existing = existing;
        this.actions = actions;
        original = Draft.fromLine(existing);
        Draft saved = restored != null && Objects.equals(existingId(), restored.getString("lineId"))
                ? Draft.fromBundle(restored) : null;
        Draft draft = saved == null ? original : saved;

        root = Ui.column(activity);
        root.setFocusableInTouchMode(true);
        root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        // This form restores its own dynamic fields rather than using their generated View IDs.
        root.setSaveFromParentEnabled(false);

        errorMessage = Ui.text(activity, "", 12, Ui.ALERT, true);
        errorMessage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        errorMessage.setBackground(Ui.round(activity, Ui.ALERT_BG, 8, 0));
        errorMessage.setPadding(dp(8), dp(4), dp(8), dp(4));

        LinearLayout settings = Ui.card(activity);
        LinearLayout settingsHeader = Ui.row(activity);
        settingsHeader.addView(heading("线路设置", 18), weighted(8));
        settingsHeader.addView(Ui.button(activity, "保存", true, this::save), WRAP_CONTENT, WRAP_CONTENT);
        settings.addView(settingsHeader, MATCH_PARENT, WRAP_CONTENT);
        Ui.space(settings, 10);
        name = new Field("线路名称（必填）", draft.name, "如：地铁 2 号线");
        settings.addView(name.box, MATCH_PARENT, WRAP_CONTENT);
        root.addView(settings, MATCH_PARENT, WRAP_CONTENT);
        Ui.space(root, 12);

        LinearLayout stations = Ui.card(activity);
        LinearLayout stationHeader = Ui.row(activity);
        stationHeader.addView(heading("站点顺序", 18), weighted(8));
        countButton = Ui.button(activity, "", false, this::chooseStationCount);
        stationHeader.addView(countButton, WRAP_CONTENT, WRAP_CONTENT);
        stations.addView(stationHeader, MATCH_PARENT, WRAP_CONTENT);
        Ui.space(stations, 6);
        stations.addView(Ui.text(activity, "按线路顺序排列。站名可留空。", 13, Ui.MUTED, false));
        Ui.space(stations, 12);
        stationList = Ui.column(activity);
        stations.addView(stationList, MATCH_PARENT, WRAP_CONTENT);
        for (String station : draft.stations) addStation(station);
        updateCountLabel();
        root.addView(stations, MATCH_PARENT, WRAP_CONTENT);
        Ui.space(root, 12);

        Button save = Ui.button(activity, "保存线路", true, this::save);
        if (existing == null) {
            root.addView(save, MATCH_PARENT, WRAP_CONTENT);
        } else {
            Button delete = Ui.button(activity, "删除线路", false, this::confirmDeletion);
            delete.setTextColor(Ui.ALERT);
            Ui.pairedButtons(root, delete, save);
        }

        content.addView(root, MATCH_PARENT, WRAP_CONTENT);
        root.requestFocus();
        // Older drafts still supply names and order, but their field indices belong to a different layout.
        if (saved != null && restored.getInt("layoutVersion") == DRAFT_LAYOUT_VERSION) {
            restoreViewState(restored);
        }
    }

    Bundle saveDraft() {
        Bundle state = snapshot().toBundle();
        state.putString("lineId", existingId());
        state.putInt("layoutVersion", DRAFT_LAYOUT_VERSION);
        List<Field> fields = orderedFields();
        for (int i = 0; i < fields.size(); i++) {
            EditText input = fields.get(i).input;
            if (input.hasFocus()) {
                state.putInt("focus", i);
                state.putInt("selectionStart", input.getSelectionStart());
                state.putInt("selectionEnd", input.getSelectionEnd());
                break;
            }
        }
        if (invalidField != null) {
            state.putInt("errorIndex", fields.indexOf(invalidField));
            state.putString("errorText", errorMessage.getText().toString());
        }
        ScrollView scroll = enclosingScroll();
        if (scroll != null) state.putInt("scrollY", scroll.getScrollY());
        return state;
    }

    void requestClose() {
        if (original.sameValues(snapshot())) {
            actions.cancel();
        } else {
            confirm("放弃更改？", "尚未保存的线路设置将丢失。", "继续编辑", "放弃更改", actions::cancel);
        }
    }

    private void chooseStationCount() {
        LinearLayout panel = Ui.column(activity);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding(dp(24), dp(8), dp(24), 0);
        NumberPicker picker = new NumberPicker(activity);
        picker.setMinValue(MIN_STATIONS);
        picker.setMaxValue(MAX_STATIONS);
        picker.setWrapSelectorWheel(false);
        picker.setValue(rows.size());
        picker.setId(View.generateViewId());
        TextView tip = Ui.text(activity, "可滑动或点按数字输入（" + MIN_STATIONS + "–" + MAX_STATIONS
                + " 站）。", 14, Ui.MUTED, false);
        tip.setLabelFor(picker.getId());
        panel.addView(tip, MATCH_PARENT, WRAP_CONTENT);
        panel.addView(picker, WRAP_CONTENT, WRAP_CONTENT);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("调整站点数量")
                .setView(panel)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, which) -> {
                    picker.clearFocus(); // Commit a number typed directly into the picker.
                    requestStationCount(picker.getValue());
                })
                .create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        dialog.show();
    }

    private void requestStationCount(int count) {
        if (count == rows.size()) return;
        if (count < rows.size() && removesNamedStations(count)) {
            int removed = rows.size() - count;
            confirm("缩短线路？", "将移除末尾 " + removed + " 站，其中有已填写的站名。",
                    "保留现状", "确认缩短", () -> resizeStations(count));
        } else {
            resizeStations(count);
        }
    }

    private boolean removesNamedStations(int count) {
        for (int i = count; i < rows.size(); i++) {
            if (!trimSpaces(rows.get(i).name.value()).isEmpty()) return true;
        }
        return false;
    }

    private void resizeStations(int count) {
        while (rows.size() < count) addStation("");
        while (rows.size() > count) {
            StationRow removed = rows.remove(rows.size() - 1);
            if (removed.name == invalidField) clearError();
            if (removed.name.input.hasFocus()) root.requestFocus();
            stationList.removeView(removed.box);
        }
        updateCountLabel();
    }

    private void addStation(String stationName) {
        StationRow row = new StationRow(rows.size() + 1, stationName);
        rows.add(row);
        stationList.addView(row.box, MATCH_PARENT, WRAP_CONTENT);
    }

    private void updateCountLabel() {
        countButton.setText(activity.getString(R.string.station_count_editor, rows.size()));
        countButton.setContentDescription(activity.getString(R.string.station_count_a11y, rows.size()));
    }

    private void save() {
        String lineName = trimSpaces(name.value());
        if (lineName.isEmpty()) {
            showError(name, "请输入线路名称。", true);
            return;
        }
        List<String> names = new ArrayList<>(rows.size());
        for (StationRow row : rows) names.add(trimSpaces(row.name.value()));
        clearError();
        String id = existing == null ? UUID.randomUUID().toString() : existing.id();
        actions.save(new MetroLine(id, lineName, names));
    }

    private void confirmDeletion() {
        confirm("删除线路？", "将删除「" + existing.name() + "」及其站点。此操作无法撤销。",
                "取消", "删除线路", () -> actions.delete(existing.id()));
    }

    private void confirm(String title, String message, String cancelLabel, String confirmLabel,
                         Runnable action) {
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton(cancelLabel, null)
                .setPositiveButton(confirmLabel, (d, which) -> action.run())
                .show();
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setTextColor(Ui.ALERT);
    }

    private void showError(Field field, String message, boolean focus) {
        clearError();
        invalidField = field;
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        params.topMargin = dp(4);
        field.box.addView(errorMessage, params);
        errorMessage.setText(message);
        if (focus) {
            field.input.requestFocus();
            field.box.post(() -> {
                if (invalidField == field) {
                    field.box.requestRectangleOnScreen(new Rect(0, 0, field.box.getWidth(), field.box.getHeight()));
                }
            });
        }
    }

    private void clearError() {
        if (invalidField == null) return;
        invalidField.box.removeView(errorMessage);
        invalidField = null;
    }

    private Draft snapshot() {
        ArrayList<String> names = new ArrayList<>(rows.size());
        for (StationRow row : rows) names.add(row.name.value());
        return new Draft(name.value(), names);
    }

    private List<Field> orderedFields() {
        List<Field> fields = new ArrayList<>(rows.size() + 1);
        fields.add(name);
        for (StationRow row : rows) fields.add(row.name);
        return fields;
    }

    private void restoreViewState(Bundle state) {
        List<Field> fields = orderedFields();
        int errorIndex = state.getInt("errorIndex", -1);
        String message = state.getString("errorText");
        if (message != null && errorIndex >= 0 && errorIndex < fields.size()) {
            showError(fields.get(errorIndex), message, false);
        }
        int focus = state.getInt("focus", -1);
        if (focus >= 0 && focus < fields.size()) {
            EditText input = fields.get(focus).input;
            input.requestFocus();
            int start = state.getInt("selectionStart", -1);
            int end = state.getInt("selectionEnd", -1);
            if (start >= 0 && end >= 0) {
                input.setSelection(Math.min(start, input.length()), Math.min(end, input.length()));
            }
        }
        if (state.containsKey("scrollY")) {
            int scrollY = state.getInt("scrollY");
            root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                                     int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    root.removeOnLayoutChangeListener(this);
                    root.post(() -> {
                        ScrollView scroll = enclosingScroll();
                        if (scroll != null) scroll.scrollTo(scroll.getScrollX(), scrollY);
                    });
                }
            });
        }
    }

    private ScrollView enclosingScroll() {
        for (ViewParent parent = root.getParent(); parent != null; parent = parent.getParent()) {
            if (parent instanceof ScrollView) return (ScrollView) parent;
        }
        return null;
    }

    private String existingId() {
        return existing == null ? null : existing.id();
    }

    private int dp(int value) {
        return Ui.dp(activity, value);
    }

    private TextView heading(String label, float size) {
        TextView view = Ui.text(activity, label, size, Ui.INK, true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) view.setAccessibilityHeading(true);
        return view;
    }

    private LinearLayout.LayoutParams weighted(int endMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f);
        params.setMarginEnd(dp(endMarginDp));
        return params;
    }

    private static String trimSpaces(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && isSpace(text.charAt(start))) start++;
        while (end > start && isSpace(text.charAt(end - 1))) end--;
        return text.substring(start, end);
    }

    private static boolean isSpace(char ch) {
        return Character.isWhitespace(ch) || Character.isSpaceChar(ch);
    }

    private final class Field {
        final LinearLayout box;
        final TextView label;
        final EditText input;

        Field(String caption, String value, String hint) {
            box = Ui.column(activity);
            label = Ui.text(activity, caption, 13, Ui.INK, true);
            input = Ui.field(activity, value, hint, NAME_INPUT, MAX_NAME_LENGTH);
            input.setId(View.generateViewId());
            label.setLabelFor(input.getId());
            box.addView(label, MATCH_PARENT, WRAP_CONTENT);
            Ui.space(box, 4);
            box.addView(input, MATCH_PARENT, WRAP_CONTENT);
            input.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) {
                    if (invalidField == Field.this) clearError();
                }
            });
        }

        String value() {
            return input.getText().toString();
        }
    }

    private final class StationRow {
        final LinearLayout box;
        final Field name;

        StationRow(int number, String station) {
            box = Ui.column(activity);
            if (number > 1) {
                Ui.space(box, 9);
                View divider = new View(activity);
                divider.setBackgroundColor(Ui.BORDER);
                box.addView(divider, MATCH_PARENT, dp(1));
                Ui.space(box, 9);
            }
            name = new Field("第 " + number + " 站 · 站名", station, "选填");
            name.label.setTextColor(Ui.ACCENT);
            box.addView(name.box, MATCH_PARENT, WRAP_CONTENT);
        }
    }

    /** Raw names so unsaved input survives recreation. */
    private static final class Draft {
        final String name;
        final ArrayList<String> stations;

        Draft(String name, ArrayList<String> stations) {
            this.name = name;
            this.stations = stations;
        }

        static Draft fromLine(MetroLine line) {
            int count = line == null ? MIN_STATIONS : line.stationCount();
            ArrayList<String> stations = new ArrayList<>(count);
            for (int i = 0; i < count; i++) stations.add(line == null ? "" : line.stationName(i));
            return new Draft(line == null ? "" : line.name(), stations);
        }

        static Draft fromBundle(Bundle state) {
            ArrayList<String> stations = state.getStringArrayList("stations");
            if (stations == null || stations.size() < MIN_STATIONS || stations.size() > MAX_STATIONS
                    || stations.contains(null)) return null;
            return new Draft(state.getString("name", ""), stations);
        }

        Bundle toBundle() {
            Bundle state = new Bundle();
            state.putString("name", name);
            state.putStringArrayList("stations", stations);
            return state;
        }

        boolean sameValues(Draft other) {
            return name.equals(other.name) && stations.equals(other.stations);
        }
    }
}
