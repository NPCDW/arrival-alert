package com.arrivalalert;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.PointF;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewParent;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RouteMap.Link;
import com.arrivalalert.core.RouteMap.Place;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** Edits a private graph draft; persistence and reference checks belong to Actions. */
public final class RouteMapEditor {
    public interface Actions {
        void save(RouteMap map);
        void delete(String id);
        void cancel();
    }

    private static final int MIN_PLACES = 2;
    private static final int MAX_PLACES = 500;
    private static final int MAX_LINKS = 2000;
    private static final int MAX_NAME = 48;
    private static final int DRAFT_VERSION = 1;
    private static final int NAME_INPUT = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS;
    private static final String[] CREATE_MODES = {"从所选地点延伸（分支）", "新建独立站序", "替换整个草稿"};

    private final Activity activity;
    private final RouteMap existing;
    private final Actions actions;
    private final Draft original;
    private final Draft draft;
    private final LinearLayout root;
    private final RouteMapView mapView;
    private final TextView summary;
    private final TextView position;
    private final TextView errorMessage;
    private final LinearLayout connections;
    private final Button selectedButton;
    private final Button targetButton;
    private final Button modeButton;
    private final Button stepButton;
    private final Field name;
    private final Field selectedName;
    private final Field newName;
    private final Field quickNames;
    private final Field quickCount;
    private String selectedId;
    private String targetId;
    private int createMode;
    private int moveStep = 80;
    private boolean updatingFields;
    private Field invalidField;

    public RouteMapEditor(Activity activity, LinearLayout content, RouteMap existing, Bundle restored,
                          Actions actions) {
        this.activity = activity;
        this.existing = existing;
        this.actions = Objects.requireNonNull(actions);
        Bundle saved = restored != null && restored.getInt("version") == DRAFT_VERSION
                && Objects.equals(existing == null ? null : existing.id(), restored.getString("existingId"))
                ? restored : null;
        Draft restoredDraft = saved == null ? null : Draft.fromBundle(saved.getBundle("draft"));
        Draft restoredOriginal = saved == null ? null : Draft.fromBundle(saved.getBundle("original"));
        if (restoredDraft != null && restoredOriginal != null
                && restoredDraft.id.equals(restoredOriginal.id)
                && (existing == null || existing.id().equals(restoredDraft.id))) {
            original = restoredOriginal;
            draft = restoredDraft;
        } else {
            saved = null;
            original = Draft.fromMap(existing);
            draft = original.copy();
        }
        selectedId = saved == null ? draft.places.get(0).id : saved.getString("selectedId");
        if (draft.place(selectedId) == null) selectedId = draft.places.get(0).id;
        targetId = saved == null ? null : saved.getString("targetId");
        createMode = saved == null ? (existing == null ? 2 : 0) : saved.getInt("createMode");
        if (createMode < 0 || createMode >= CREATE_MODES.length) createMode = 0;
        moveStep = saved == null ? 80 : saved.getInt("moveStep", 80);
        if (moveStep != 30 && moveStep != 80 && moveStep != 160) moveStep = 80;

        root = Ui.column(activity);
        root.setFocusableInTouchMode(true);
        root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.setSaveFromParentEnabled(false);
        errorMessage = Ui.text(activity, "", 13, Ui.ALERT, true);
        errorMessage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        errorMessage.setBackground(Ui.round(activity, Ui.ALERT_BG, 8, 0));
        errorMessage.setPadding(dp(10), dp(8), dp(10), dp(8));
        errorMessage.setVisibility(View.GONE);

        LinearLayout settings = Ui.card(activity);
        LinearLayout settingsHeader = Ui.row(activity);
        settingsHeader.addView(heading("线路图设置", 18), weighted());
        settingsHeader.addView(Ui.button(activity, "保存", true, this::save), Ui.WRAP, Ui.WRAP);
        settings.addView(settingsHeader, Ui.MATCH, Ui.WRAP);
        Ui.space(settings, 10);
        name = new Field("线路图名称（必填）", draft.name, "如：城市地铁", MAX_NAME, NAME_INPUT);
        settings.addView(name.box, Ui.MATCH, Ui.WRAP);
        Ui.space(settings, 6);
        settings.addView(errorMessage, Ui.MATCH, Ui.WRAP);
        addCard(settings);

        LinearLayout preview = Ui.card(activity);
        preview.addView(heading("线路图示意图", 18), Ui.MATCH, Ui.WRAP);
        summary = Ui.text(activity, "", 13, Ui.MUTED, false);
        preview.addView(summary, Ui.MATCH, Ui.WRAP);
        Ui.space(preview, 8);
        mapView = new RouteMapView(activity, draft.toMap());
        mapView.setOnPlaceClickListener(this::selectPlace);
        mapView.setSelectedPlace(selectedId);
        preview.addView(mapView, Ui.MATCH, dp(300));
        Ui.space(preview, 8);
        preview.addView(Ui.text(activity, "点选地点编辑；双指缩放、单指平移。位置仅用于示意，不代表实际距离。", 13, Ui.MUTED, false));
        Ui.space(preview, 8);
        preview.addView(Ui.button(activity, "管理全部连接", false, () -> chooseConnection(null)), Ui.MATCH, Ui.WRAP);
        addCard(preview);

        LinearLayout placeCard = Ui.card(activity);
        placeCard.addView(heading("地点与连接", 18), Ui.MATCH, Ui.WRAP);
        Ui.space(placeCard, 8);
        selectedButton = Ui.button(activity, "", false, this::choosePlace);
        placeCard.addView(selectedButton, Ui.MATCH, Ui.WRAP);
        Ui.space(placeCard, 10);
        selectedName = new Field("所选地点名称（选填）", "", "可留空，也可与其他地点同名", MAX_NAME, NAME_INPUT);
        placeCard.addView(selectedName.box, Ui.MATCH, Ui.WRAP);
        Ui.space(placeCard, 8);
        placeCard.addView(Ui.text(activity, "同名地点仍各自独立。换乘或汇合时，请连接到已有地点。", 13, Ui.MUTED, false));
        Ui.space(placeCard, 10);
        position = Ui.text(activity, "", 13, Ui.MUTED, false);
        placeCard.addView(position, Ui.MATCH, Ui.WRAP);
        stepButton = Ui.button(activity, "", false, this::chooseMoveStep);
        placeCard.addView(stepButton, Ui.MATCH, Ui.WRAP);
        Ui.space(placeCard, 6);
        Ui.pairedButtons(placeCard,
                Ui.button(activity, "← 向左", false, () -> moveSelected(-moveStep, 0)),
                Ui.button(activity, "向右 →", false, () -> moveSelected(moveStep, 0)));
        Ui.space(placeCard, 6);
        Ui.pairedButtons(placeCard,
                Ui.button(activity, "↑ 向上", false, () -> moveSelected(0, -moveStep)),
                Ui.button(activity, "向下 ↓", false, () -> moveSelected(0, moveStep)));
        Ui.space(placeCard, 14);
        placeCard.addView(heading("连接已有地点", 15), Ui.MATCH, Ui.WRAP);
        Ui.space(placeCard, 6);
        targetButton = Ui.button(activity, "", false, this::chooseConnectionTarget);
        placeCard.addView(targetButton, Ui.MATCH, Ui.WRAP);
        Ui.space(placeCard, 6);
        placeCard.addView(Ui.button(activity, "建立双向连接", false, this::connectSelected), Ui.MATCH, Ui.WRAP);
        Ui.space(placeCard, 8);
        connections = Ui.column(activity);
        placeCard.addView(connections, Ui.MATCH, Ui.WRAP);
        Ui.space(placeCard, 10);
        Button deletePlace = Ui.button(activity, "删除所选地点", false, this::confirmPlaceDeletion);
        deletePlace.setTextColor(Ui.ALERT);
        placeCard.addView(deletePlace, Ui.MATCH, Ui.WRAP);
        addCard(placeCard);

        LinearLayout add = Ui.card(activity);
        add.addView(heading("新增地点与分支", 18), Ui.MATCH, Ui.WRAP);
        Ui.space(add, 8);
        newName = new Field("新地点名称（选填）", saved == null ? "" : saved.getString("newName", ""),
                "可留空", MAX_NAME, NAME_INPUT);
        add.addView(newName.box, Ui.MATCH, Ui.WRAP);
        Ui.space(add, 8);
        Ui.pairedButtons(add, Ui.button(activity, "新增独立地点", false, () -> addPlace(false)),
                Ui.button(activity, "从所选地点新增分支", false, () -> addPlace(true)));
        addCard(add);

        LinearLayout quick = Ui.card(activity);
        quick.addView(heading("按连续站序快速创建", 18), Ui.MATCH, Ui.WRAP);
        Ui.space(quick, 6);
        quick.addView(Ui.text(activity, "按输入顺序创建地点并逐个连接。每行一个，也可用逗号或 → 分隔；空行会创建未命名地点。", 13, Ui.MUTED, false));
        Ui.space(quick, 8);
        modeButton = Ui.button(activity, "", false, this::chooseCreateMode);
        quick.addView(modeButton, Ui.MATCH, Ui.WRAP);
        Ui.space(quick, 8);
        quickNames = new Field("连续站序", saved == null ? "" : saved.getString("quickNames", ""),
                "如：起点\n换乘地点\n终点", MAX_PLACES * (MAX_NAME + 2),
                NAME_INPUT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        quickNames.input.setSingleLine(false);
        quickNames.input.setMinLines(3);
        quickNames.input.setMaxLines(7);
        quickNames.input.setGravity(Gravity.TOP | Gravity.START);
        quick.addView(quickNames.box, Ui.MATCH, Ui.WRAP);
        Ui.space(quick, 8);
        quick.addView(Ui.button(activity, "按以上站序创建", false, this::createNamedSequence), Ui.MATCH, Ui.WRAP);
        Ui.space(quick, 12);
        quickCount = new Field("或创建空名地点数量", saved == null ? "2" : saved.getString("quickCount", "2"),
                "1–500", 3, InputType.TYPE_CLASS_NUMBER);
        quick.addView(quickCount.box, Ui.MATCH, Ui.WRAP);
        Ui.space(quick, 8);
        quick.addView(Ui.button(activity, "按数量创建连续站序", false, this::createUnnamedSequence), Ui.MATCH, Ui.WRAP);
        addCard(quick);

        Ui.pairedButtons(root, Ui.button(activity, "取消", false, this::requestClose),
                Ui.button(activity, "保存线路图", true, this::save));
        if (existing != null) {
            Ui.space(root, 10);
            Button delete = Ui.button(activity, "删除线路图", false, this::confirmMapDeletion);
            delete.setTextColor(Ui.ALERT);
            root.addView(delete, Ui.MATCH, Ui.WRAP);
        }

        name.watch(value -> { draft.name = value; clearError(); refreshGraph(false); });
        selectedName.watch(value -> {
            if (updatingFields) return;
            Node node = draft.place(selectedId);
            if (node == null) return;
            node.name = value;
            clearError();
            selectedButton.setText(activity.getString(R.string.map_selected_place, nodeLabel(node.id)));
            refreshGraph(false);
        });
        newName.watch(value -> clearError());
        quickNames.watch(value -> clearError());
        quickCount.watch(value -> clearError());
        content.addView(root, Ui.MATCH, Ui.WRAP);
        refreshSelection();
        refreshGraph(false);
        updateModeLabels();
        root.requestFocus();
        if (saved != null) {
            mapView.restoreViewport(saved.getBundle("viewport"));
            restoreViewState(saved);
        }
    }

    public Bundle saveDraft() {
        Bundle state = new Bundle();
        state.putInt("version", DRAFT_VERSION);
        state.putString("existingId", existing == null ? null : existing.id());
        state.putBundle("original", original.toBundle());
        state.putBundle("draft", draft.toBundle());
        state.putString("selectedId", selectedId);
        state.putString("targetId", targetId);
        state.putString("newName", newName.value());
        state.putString("quickNames", quickNames.value());
        state.putString("quickCount", quickCount.value());
        state.putInt("createMode", createMode);
        state.putInt("moveStep", moveStep);
        state.putBundle("viewport", mapView.saveViewport());
        List<Field> fields = fields();
        for (int i = 0; i < fields.size(); i++) {
            EditText input = fields.get(i).input;
            if (input.hasFocus()) {
                state.putInt("focus", i);
                state.putInt("selectionStart", input.getSelectionStart());
                state.putInt("selectionEnd", input.getSelectionEnd());
                break;
            }
        }
        if (errorMessage.getVisibility() == View.VISIBLE) {
            state.putString("error", errorMessage.getText().toString());
            state.putInt("errorField", fields.indexOf(invalidField));
        }
        ScrollView scroll = enclosingScroll();
        if (scroll != null) state.putInt("scrollY", scroll.getScrollY());
        return state;
    }

    public void requestClose() {
        if (original.sameValues(draft) && newName.value().isEmpty() && quickNames.value().isEmpty()) {
            actions.cancel();
        } else {
            confirm("放弃更改？", "尚未保存的线路图、地点、连接和输入内容将丢失。", "继续编辑", "放弃更改", actions::cancel);
        }
    }

    private void save() {
        if (trimSpaces(name.value()).isEmpty()) {
            showError(name, "请输入线路图名称。", true);
            return;
        }
        RouteMap map;
        try {
            map = draft.toMap();
        } catch (IllegalArgumentException exception) {
            showError(null, "线路图暂时无法保存，请检查地点数量、名称、位置和连接。", true);
            return;
        }
        clearError();
        // The caller validates saved paths and active rides before committing this draft.
        actions.save(map);
    }

    private void selectPlace(String id) {
        if (draft.place(id) == null) return;
        selectedId = id;
        clearError();
        refreshSelection();
        mapView.setSelectedPlace(id);
        mapView.focusPlace(id);
    }

    private void choosePlace() {
        String[] labels = new String[draft.places.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = nodeLabel(draft.places.get(i).id);
        new AlertDialog.Builder(activity).setTitle("选择地点（同名地点按序号区分）")
                .setItems(labels, (dialog, which) -> selectPlace(draft.places.get(which).id))
                .setNegativeButton("取消", null).show();
    }

    private void refreshSelection() {
        Node selected = draft.place(selectedId);
        if (selected == null) return;
        updatingFields = true;
        selectedButton.setText(activity.getString(R.string.map_selected_place, nodeLabel(selectedId)));
        selectedName.input.setText(selected.name);
        selectedName.input.setSelection(selectedName.input.length());
        updatingFields = false;
        updatePosition();
        if (draft.place(targetId) == null || Objects.equals(selectedId, targetId) || hasConnection(selectedId, targetId)) targetId = null;
        updateTargetLabel();
        refreshConnections();
    }

    private void updatePosition() {
        Node node = draft.place(selectedId);
        if (node != null) position.setText(activity.getString(R.string.map_place_position, coordinate(node.x), coordinate(node.y)));
    }

    private void moveSelected(float dx, float dy) {
        Node node = draft.place(selectedId);
        if (node == null) return;
        float x = node.x + dx;
        float y = node.y + dy;
        if (!Float.isFinite(x) || !Float.isFinite(y) || Math.abs(x) > 1_000_000 || Math.abs(y) > 1_000_000) {
            showError(null, "该方向的位置已超出可编辑范围，请换一个方向。", true);
            return;
        }
        node.x = x;
        node.y = y;
        clearError();
        updatePosition();
        refreshGraph(false);
        mapView.focusPlace(selectedId);
    }

    private void chooseMoveStep() {
        String[] labels = {"小步：30", "常规：80", "大步：160"};
        int[] values = {30, 80, 160};
        new AlertDialog.Builder(activity).setTitle("调整示意位置的移动步长")
                .setItems(labels, (dialog, which) -> { moveStep = values[which]; updateModeLabels(); })
                .setNegativeButton("取消", null).show();
    }

    private void chooseConnectionTarget() {
        List<Node> candidates = new ArrayList<>();
        for (Node node : draft.places) {
            if (!node.id.equals(selectedId) && !hasConnection(selectedId, node.id)) candidates.add(node);
        }
        if (candidates.isEmpty()) {
            showError(null, "没有可连接的其他地点。可以先新增地点或分支。", true);
            return;
        }
        String[] labels = new String[candidates.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = nodeLabel(candidates.get(i).id);
        new AlertDialog.Builder(activity).setTitle("连接到已有地点（共享该地点）")
                .setItems(labels, (dialog, which) -> {
                    targetId = candidates.get(which).id;
                    updateTargetLabel();
                    clearError();
                }).setNegativeButton("取消", null).show();
    }

    private void updateTargetLabel() {
        targetButton.setText(targetId == null ? "选择要连接的已有地点" : "连接到：" + nodeLabel(targetId));
    }

    private void connectSelected() {
        if (draft.place(selectedId) == null || draft.place(targetId) == null) {
            showError(null, "请先选择要连接的已有地点。", true);
            return;
        }
        if (selectedId.equals(targetId) || hasConnection(selectedId, targetId)) {
            showError(null, "不能连接到自身，也不能重复建立同一条双向连接。", true);
            return;
        }
        if (draft.links.size() >= MAX_LINKS) {
            showError(null, "每张线路图最多保留 2000 条连接。请先移除不需要的连接。", true);
            return;
        }
        draft.links.add(new Edge(newId(), selectedId, targetId));
        targetId = null;
        clearError();
        refreshSelection();
        refreshGraph(false);
    }

    private boolean hasConnection(String from, String to) {
        if (from == null || to == null) return false;
        for (Edge edge : draft.links) {
            if ((edge.from.equals(from) && edge.to.equals(to)) || (edge.from.equals(to) && edge.to.equals(from))) return true;
        }
        return false;
    }

    private List<Edge> edgesFor(String id) {
        List<Edge> result = new ArrayList<>();
        for (Edge edge : draft.links) if (id == null || edge.from.equals(id) || edge.to.equals(id)) result.add(edge);
        return result;
    }

    private void refreshConnections() {
        connections.removeAllViews();
        List<Edge> edges = edgesFor(selectedId);
        connections.addView(Ui.text(activity, "此地点有 " + edges.size() + " 条双向连接", 13, Ui.MUTED, false));
        int shown = Math.min(6, edges.size());
        for (int i = 0; i < shown; i++) {
            Edge edge = edges.get(i);
            String other = edge.from.equals(selectedId) ? edge.to : edge.from;
            Ui.space(connections, 6);
            LinearLayout row = Ui.row(activity);
            row.addView(Ui.text(activity, "连至 " + nodeLabel(other), 14, Ui.INK, false), weighted());
            row.addView(Ui.button(activity, "断开", false, () -> confirmDisconnection(edge)), Ui.WRAP, Ui.WRAP);
            connections.addView(row, Ui.MATCH, Ui.WRAP);
        }
        if (edges.size() > shown) {
            Ui.space(connections, 6);
            connections.addView(Ui.button(activity, "查看此地点全部 " + edges.size() + " 条连接", false,
                    () -> chooseConnection(selectedId)), Ui.MATCH, Ui.WRAP);
        }
    }

    private void chooseConnection(String placeId) {
        List<Edge> edges = edgesFor(placeId);
        if (edges.isEmpty()) {
            new AlertDialog.Builder(activity).setTitle("连接管理").setMessage("目前没有连接。可选择地点后建立双向连接。")
                    .setPositiveButton("知道了", null).show();
            return;
        }
        String[] labels = new String[edges.size()];
        for (int i = 0; i < labels.length; i++) {
            Edge edge = edges.get(i);
            labels[i] = nodeLabel(edge.from) + " ↔ " + nodeLabel(edge.to);
        }
        new AlertDialog.Builder(activity).setTitle("选择要断开的连接")
                .setItems(labels, (dialog, which) -> confirmDisconnection(edges.get(which)))
                .setNegativeButton("取消", null).show();
    }

    private void confirmDisconnection(Edge edge) {
        confirm("断开连接？", "将从当前草稿断开「" + nodeLabel(edge.from) + "」与「" + nodeLabel(edge.to)
                        + "」的双向连接。已有线路的引用会在保存时检查。", "保留连接", "断开", () -> {
                    draft.links.remove(edge);
                    clearError();
                    refreshSelection();
                    refreshGraph(false);
                });
    }

    private void confirmPlaceDeletion() {
        Node node = draft.place(selectedId);
        if (node == null) return;
        if (draft.places.size() <= MIN_PLACES) {
            showError(null, "每张线路图至少需要 2 个地点。", true);
            return;
        }
        int linked = edgesFor(node.id).size();
        confirm("删除地点？", "将从当前草稿移除「" + nodeLabel(node.id) + "」及其 " + linked
                + " 条连接。已有线路的引用会在保存时检查。", "保留地点", "删除地点", () -> {
            int index = draft.places.indexOf(node);
            draft.places.remove(node);
            draft.links.removeIf(edge -> edge.from.equals(node.id) || edge.to.equals(node.id));
            selectedId = draft.places.get(Math.min(index, draft.places.size() - 1)).id;
            clearError();
            refreshSelection();
            refreshGraph(false);
        });
    }

    private void addPlace(boolean branch) {
        if (draft.places.size() >= MAX_PLACES) {
            showError(newName, "每张线路图最多保留 500 个地点。", true);
            return;
        }
        Node from = branch ? draft.place(selectedId) : null;
        if (branch && from == null) {
            showError(null, "请先选择分支的起始地点。", true);
            return;
        }
        if (branch && draft.links.size() >= MAX_LINKS) {
            showError(null, "每张线路图最多保留 2000 条连接。", true);
            return;
        }
        PointF point = nextPosition(from);
        Node node = new Node(newId(), newName.value(), point.x, point.y);
        draft.places.add(node);
        if (from != null) draft.links.add(new Edge(newId(), from.id, node.id));
        selectedId = node.id;
        newName.input.setText("");
        clearError();
        refreshSelection();
        refreshGraph(false);
        mapView.focusPlace(selectedId);
    }

    private void chooseCreateMode() {
        new AlertDialog.Builder(activity).setTitle("连续站序的创建方式")
                .setItems(CREATE_MODES, (dialog, which) -> { createMode = which; updateModeLabels(); })
                .setNegativeButton("取消", null).show();
    }

    private void updateModeLabels() {
        modeButton.setText(activity.getString(R.string.map_create_mode, CREATE_MODES[createMode]));
        stepButton.setText(activity.getString(R.string.map_move_step, moveStep));
    }

    private void createNamedSequence() {
        String raw = quickNames.value();
        if (raw.isEmpty()) {
            showError(quickNames, "请输入连续站序，或使用下方数量创建空名地点。", true);
            return;
        }
        String normalized = raw.replace("\r\n", "\n").replace('\r', '\n').replace("->", "→");
        List<String> names = Arrays.asList(normalized.split("[\n,，、→>]", -1));
        for (int i = 0; i < names.size(); i++) {
            if (trimSpaces(names.get(i)).length() > MAX_NAME) {
                showError(quickNames, "第 " + (i + 1) + " 个地点名称超过 48 个字符，请缩短后再创建。", true);
                return;
            }
        }
        requestSequence(names, quickNames);
    }

    private void createUnnamedSequence() {
        int count;
        try {
            count = Integer.parseInt(trimSpaces(quickCount.value()));
        } catch (NumberFormatException exception) {
            showError(quickCount, "请输入 1–500 之间的地点数量。", true);
            return;
        }
        if (count < 1 || count > MAX_PLACES) {
            showError(quickCount, "地点数量需在 1–500 之间。", true);
            return;
        }
        List<String> names = new ArrayList<>(count);
        for (int i = 0; i < count; i++) names.add("");
        requestSequence(names, quickCount);
    }

    private void requestSequence(List<String> names, Field field) {
        boolean replace = createMode == 2;
        boolean attach = createMode == 0;
        if (replace && names.size() < MIN_PLACES) {
            showError(field, "替换整个草稿时，连续站序至少需要 2 个地点。", true);
            return;
        }
        if (names.size() + (replace ? 0 : draft.places.size()) > MAX_PLACES) {
            showError(field, "创建后将超过 500 个地点，请减少数量或更换创建方式。", true);
            return;
        }
        if (names.size() - 1 + (attach ? 1 : 0) + (replace ? 0 : draft.links.size()) > MAX_LINKS) {
            showError(field, "创建后将超过 2000 条连接，请减少数量或先移除连接。", true);
            return;
        }
        if (attach && draft.place(selectedId) == null) {
            showError(null, "请先选择连续站序的起始地点。", true);
            return;
        }
        if (replace) {
            confirm("替换整个草稿？", "将用新的连续站序替换草稿内全部地点和连接，地点将重新创建。已有线路的引用会在保存时检查。",
                    "保留草稿", "替换草稿", () -> applySequence(names, true, false));
        } else {
            applySequence(names, false, attach);
        }
    }

    private void applySequence(List<String> names, boolean replace, boolean attach) {
        Node previous = attach ? draft.place(selectedId) : null;
        if (replace) {
            draft.places.clear();
            draft.links.clear();
            targetId = null;
        }
        String firstId = null;
        for (String value : names) {
            PointF point = nextPosition(previous);
            Node node = new Node(newId(), trimSpaces(value), point.x, point.y);
            if (firstId == null) firstId = node.id;
            draft.places.add(node);
            if (previous != null) draft.links.add(new Edge(newId(), previous.id, node.id));
            previous = node;
        }
        selectedId = firstId;
        quickNames.input.setText("");
        clearError();
        refreshSelection();
        refreshGraph(true);
        mapView.announceForAccessibility("已创建 " + names.size() + " 个地点的连续站序，尚未保存。");
    }

    private PointF nextPosition(Node anchor) {
        float originX = anchor == null ? 0 : anchor.x;
        float originY = anchor == null ? 0 : anchor.y;
        if (anchor == null) {
            if (draft.places.isEmpty()) return new PointF(0, 0);
            for (Node node : draft.places) originY = Math.max(originY, node.y);
            originY += 140;
            if (positionFree(originX, originY)) return new PointF(originX, originY);
        }
        int[][] directions = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}, {1, 1}, {-1, 1}, {1, -1}, {-1, -1}};
        for (int ring = 1; ring <= MAX_PLACES; ring++) {
            for (int[] direction : directions) {
                float x = originX + direction[0] * ring * 140;
                float y = originY + direction[1] * ring * 140;
                if (positionFree(x, y)) return new PointF(x, y);
            }
        }
        return new PointF(originX + (MAX_PLACES + 1) * 140, originY);
    }

    private boolean positionFree(float x, float y) {
        for (Node node : draft.places) if (Math.hypot(node.x - x, node.y - y) < 70) return false;
        return true;
    }

    private void confirmMapDeletion() {
        if (existing == null) return;
        confirm("删除线路图？", "将请求删除「" + existing.name() + "」。如仍有线路引用，需先调整或删除关联线路。",
                "取消", "删除线路图", () -> actions.delete(existing.id()));
    }

    private void refreshGraph(boolean resetViewport) {
        mapView.setMap(draft.toMap());
        mapView.setSelectedPlace(selectedId);
        if (resetViewport) mapView.resetViewport();
        summary.setText(activity.getString(R.string.map_graph_summary, draft.places.size(), draft.links.size()));
    }

    private String nodeLabel(String id) {
        for (int i = 0; i < draft.places.size(); i++) {
            Node node = draft.places.get(i);
            if (node.id.equals(id)) {
                String value = trimSpaces(node.name);
                return "第 " + (i + 1) + " 个 · " + (value.isEmpty() ? "未命名地点" : value);
            }
        }
        return "地点已移除";
    }

    private void confirm(String title, String message, String negative, String positive, Runnable action) {
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(title).setMessage(message)
                .setNegativeButton(negative, null).setPositiveButton(positive, (d, which) -> action.run()).show();
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setTextColor(Ui.ALERT);
    }

    private void showError(Field field, String message, boolean focus) {
        invalidField = field;
        errorMessage.setText(message);
        errorMessage.setVisibility(View.VISIBLE);
        if (focus && field != null) field.input.requestFocus();
        if (focus) errorMessage.post(() -> errorMessage.requestRectangleOnScreen(
                new Rect(0, 0, errorMessage.getWidth(), errorMessage.getHeight())));
    }

    private void clearError() {
        invalidField = null;
        errorMessage.setVisibility(View.GONE);
    }

    private List<Field> fields() {
        return Arrays.asList(name, selectedName, newName, quickNames, quickCount);
    }

    private void restoreViewState(Bundle state) {
        List<Field> fields = fields();
        String error = state.getString("error");
        int errorField = state.getInt("errorField", -1);
        if (error != null) showError(errorField >= 0 && errorField < fields.size() ? fields.get(errorField) : null, error, false);
        int focus = state.getInt("focus", -1);
        if (focus >= 0 && focus < fields.size()) {
            EditText input = fields.get(focus).input;
            input.requestFocus();
            int start = state.getInt("selectionStart", -1);
            int end = state.getInt("selectionEnd", -1);
            if (start >= 0 && end >= 0) input.setSelection(Math.min(start, input.length()), Math.min(end, input.length()));
        }
        if (state.containsKey("scrollY")) {
            int scrollY = state.getInt("scrollY");
            root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override public void onLayoutChange(View view, int left, int top, int right, int bottom,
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

    private void addCard(LinearLayout card) {
        root.addView(card, Ui.MATCH, Ui.WRAP);
        Ui.space(root, 12);
    }

    private TextView heading(String value, float size) {
        TextView text = Ui.text(activity, value, size, Ui.INK, true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) text.setAccessibilityHeading(true);
        return text;
    }

    private LinearLayout.LayoutParams weighted() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
        params.setMarginEnd(dp(8));
        return params;
    }

    private int dp(int value) {
        return Ui.dp(activity, value);
    }

    private static String coordinate(float value) {
        return String.format(Locale.CHINA, value == Math.rint(value) ? "%.0f" : "%.1f", value);
    }

    private static String newId() {
        return UUID.randomUUID().toString();
    }

    private static String trimSpaces(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && isSpace(value.charAt(start))) start++;
        while (end > start && isSpace(value.charAt(end - 1))) end--;
        return value.substring(start, end);
    }

    private static boolean isSpace(char value) {
        return Character.isWhitespace(value) || Character.isSpaceChar(value);
    }

    private final class Field {
        final LinearLayout box;
        final EditText input;

        Field(String caption, String value, String hint, int maxLength, int inputType) {
            box = Ui.column(activity);
            TextView label = Ui.text(activity, caption, 13, Ui.INK, true);
            input = Ui.field(activity, value, hint, inputType, maxLength);
            input.setId(View.generateViewId());
            input.setSaveEnabled(false);
            label.setLabelFor(input.getId());
            box.addView(label, Ui.MATCH, Ui.WRAP);
            Ui.space(box, 4);
            box.addView(input, Ui.MATCH, Ui.WRAP);
        }

        void watch(Consumer<String> listener) {
            input.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable text) { listener.accept(text.toString()); }
            });
        }

        String value() {
            return input.getText().toString();
        }
    }

    private static final class Node {
        final String id;
        String name;
        float x;
        float y;

        Node(String id, String name, float x, float y) {
            this.id = id;
            this.name = name;
            this.x = x;
            this.y = y;
        }
    }

    private static final class Edge {
        final String id;
        final String from;
        final String to;

        Edge(String id, String from, String to) {
            this.id = id;
            this.from = from;
            this.to = to;
        }
    }

    private static final class Draft {
        final String id;
        String name;
        final ArrayList<Node> places = new ArrayList<>();
        final ArrayList<Edge> links = new ArrayList<>();

        Draft(String id, String name) {
            this.id = id;
            this.name = name;
        }

        static Draft fromMap(RouteMap map) {
            Draft draft = new Draft(map == null ? newId() : map.id(), map == null ? "" : map.name());
            if (map == null) {
                Node first = new Node(newId(), "", 0, 0);
                Node second = new Node(newId(), "", 140, 0);
                draft.places.add(first);
                draft.places.add(second);
                draft.links.add(new Edge(newId(), first.id, second.id));
            } else {
                for (Place place : map.places()) draft.places.add(new Node(place.id(), place.name(), place.x(), place.y()));
                for (Link link : map.links()) draft.links.add(new Edge(link.id(), link.from(), link.to()));
            }
            return draft;
        }

        Draft copy() {
            Draft copy = new Draft(id, name);
            for (Node node : places) copy.places.add(new Node(node.id, node.name, node.x, node.y));
            for (Edge edge : links) copy.links.add(new Edge(edge.id, edge.from, edge.to));
            return copy;
        }

        Node place(String id) {
            for (Node node : places) if (node.id.equals(id)) return node;
            return null;
        }

        RouteMap toMap() {
            List<Place> nodes = new ArrayList<>(places.size());
            for (Node node : places) nodes.add(new Place(node.id, trimSpaces(node.name), node.x, node.y));
            List<Link> edges = new ArrayList<>(links.size());
            for (Edge edge : links) edges.add(new Link(edge.id, edge.from, edge.to));
            String value = trimSpaces(name);
            return new RouteMap(id, value.isEmpty() ? "未命名线路图" : value, nodes, edges);
        }

        Bundle toBundle() {
            Bundle state = new Bundle();
            state.putString("id", id);
            state.putString("name", name);
            ArrayList<String> ids = new ArrayList<>();
            ArrayList<String> names = new ArrayList<>();
            float[] x = new float[places.size()];
            float[] y = new float[places.size()];
            for (int i = 0; i < places.size(); i++) {
                Node node = places.get(i);
                ids.add(node.id);
                names.add(node.name);
                x[i] = node.x;
                y[i] = node.y;
            }
            state.putStringArrayList("placeIds", ids);
            state.putStringArrayList("placeNames", names);
            state.putFloatArray("x", x);
            state.putFloatArray("y", y);
            ArrayList<String> edgeIds = new ArrayList<>();
            ArrayList<String> from = new ArrayList<>();
            ArrayList<String> to = new ArrayList<>();
            for (Edge edge : links) {
                edgeIds.add(edge.id);
                from.add(edge.from);
                to.add(edge.to);
            }
            state.putStringArrayList("linkIds", edgeIds);
            state.putStringArrayList("from", from);
            state.putStringArrayList("to", to);
            return state;
        }

        static Draft fromBundle(Bundle state) {
            if (state == null) return null;
            String id = state.getString("id");
            String name = state.getString("name");
            ArrayList<String> ids = state.getStringArrayList("placeIds");
            ArrayList<String> names = state.getStringArrayList("placeNames");
            float[] x = state.getFloatArray("x");
            float[] y = state.getFloatArray("y");
            ArrayList<String> links = state.getStringArrayList("linkIds");
            ArrayList<String> from = state.getStringArrayList("from");
            ArrayList<String> to = state.getStringArrayList("to");
            if (id == null || id.isEmpty() || name == null || name.length() > MAX_NAME || ids == null || names == null
                    || x == null || y == null || ids.size() < MIN_PLACES || ids.size() > MAX_PLACES
                    || names.size() != ids.size() || x.length != ids.size() || y.length != ids.size()
                    || links == null || from == null || to == null || links.size() > MAX_LINKS
                    || links.size() != from.size() || links.size() != to.size()) return null;
            Set<String> seen = new HashSet<>();
            Draft draft = new Draft(id, name);
            for (int i = 0; i < ids.size(); i++) {
                String nodeId = ids.get(i);
                String nodeName = names.get(i);
                if (nodeId == null || nodeId.isEmpty() || !seen.add(nodeId) || nodeName == null
                        || nodeName.length() > MAX_NAME || !Float.isFinite(x[i]) || !Float.isFinite(y[i])) return null;
                draft.places.add(new Node(nodeId, nodeName, x[i], y[i]));
            }
            for (int i = 0; i < links.size(); i++) {
                if (links.get(i) == null || from.get(i) == null || to.get(i) == null) return null;
                draft.links.add(new Edge(links.get(i), from.get(i), to.get(i)));
            }
            try {
                draft.toMap(); // Validate topology without touching the store.
                return draft;
            } catch (IllegalArgumentException exception) {
                return null;
            }
        }

        boolean sameValues(Draft other) {
            if (!id.equals(other.id) || !name.equals(other.name) || places.size() != other.places.size()
                    || links.size() != other.links.size()) return false;
            for (int i = 0; i < places.size(); i++) {
                Node left = places.get(i);
                Node right = other.places.get(i);
                if (!left.id.equals(right.id) || !left.name.equals(right.name)
                        || Float.compare(left.x, right.x) != 0 || Float.compare(left.y, right.y) != 0) return false;
            }
            for (int i = 0; i < links.size(); i++) {
                Edge left = links.get(i);
                Edge right = other.links.get(i);
                if (!left.id.equals(right.id) || !left.from.equals(right.from) || !left.to.equals(right.to)) return false;
            }
            return true;
        }
    }
}
