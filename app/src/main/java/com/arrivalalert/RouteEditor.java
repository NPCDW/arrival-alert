package com.arrivalalert;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewParent;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RoutePath;
import com.arrivalalert.core.RoutePlanner;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

final class RouteEditor {
    interface Actions {
        void save(RoutePath route);
        void delete(String id);
        void cancel();
    }

    private final Activity activity;
    private final List<RouteMap> maps;
    private final RoutePath existing;
    private final Actions actions;
    private final LinearLayout root;
    private final EditText name;
    private final Button mapButton;
    private final TextView selectionSummary;
    private final LinearLayout diagram;
    private final TextView preview;
    private final TextView error;
    private final String id;
    private final ArrayList<String> vias = new ArrayList<>();
    private final String initialMap;
    private final String initialOrigin;
    private final String initialTarget;
    private final List<String> initialVias;
    private final String initialName;
    private RouteMap map;
    private String origin;
    private String target;
    private RoutePath candidate;
    private boolean regenerate;
    private RouteMapView mapView;

    RouteEditor(Activity activity, LinearLayout content, List<RouteMap> maps, RoutePath existing,
                Bundle restored, Actions actions) {
        this.activity = activity;
        this.maps = maps;
        this.existing = existing;
        this.actions = actions;
        String existingId = existing == null ? null : existing.id();
        if (restored != null && !Objects.equals(existingId, restored.getString("existing"))) restored = null;
        id = restored == null ? existing == null ? UUID.randomUUID().toString() : existing.id()
                : restored.getString("id", UUID.randomUUID().toString());
        map = findMap(existing == null ? maps.get(0).id() : existing.mapId());
        if (map == null) map = maps.get(0);
        origin = existing == null ? null : existing.placeIds().get(0);
        target = existing == null ? null : existing.placeIds().get(existing.placeIds().size() - 1);
        if (existing != null) vias.addAll(existing.viaIds());
        initialMap = map.id();
        initialOrigin = origin;
        initialTarget = target;
        initialVias = new ArrayList<>(vias);
        initialName = existing == null ? "" : existing.name();
        if (restored != null) {
            RouteMap savedMap = findMap(restored.getString("map"));
            if (savedMap != null) {
                map = savedMap;
                origin = restored.getString("origin");
                target = restored.getString("target");
                vias.clear();
                ArrayList<String> savedVias = restored.getStringArrayList("vias");
                if (savedVias != null) vias.addAll(savedVias);
            }
        }

        regenerate = restored != null && restored.getBoolean("regenerate");
        root = Ui.column(activity);
        root.setSaveFromParentEnabled(false);
        LinearLayout settings = Ui.card(activity);
        settings.addView(Ui.text(activity, "从线路图摘取线路", 20, Ui.INK, true));
        Ui.space(settings, 6);
        settings.addView(Ui.text(activity, "在图中点按地点，设为起点、终点或追加途经点；选齐起终点后自动连接。", 14, Ui.MUTED, false));
        Ui.space(settings, 12);
        settings.addView(Ui.text(activity, "线路名称", 13, Ui.MUTED, true));
        Ui.space(settings, 4);
        name = Ui.field(activity, restored == null ? initialName : restored.getString("name", ""),
                "如：家到公司", InputType.TYPE_CLASS_TEXT, MetroLine.MAX_NAME_LENGTH);
        settings.addView(name, Ui.MATCH, Ui.WRAP);
        Ui.space(settings, 12);
        mapButton = choice(settings, "来源线路图", this::chooseMap);
        root.addView(settings, Ui.MATCH, Ui.WRAP);
        Ui.space(root, 12);
        LinearLayout overview = Ui.card(activity);
        overview.addView(Ui.text(activity, "在图中选点并预览线路", 18, Ui.INK, true));
        Ui.space(overview, 6);
        overview.addView(Ui.text(activity, "点按图中地点设置起终点、追加或移除途经点；途经点按添加顺序经过。双指缩放、单指平移可查看完整线路图。", 13, Ui.MUTED, false));
        Ui.space(overview, 8);
        selectionSummary = Ui.text(activity, "", 15, Ui.INK, true);
        overview.addView(selectionSummary, Ui.MATCH, Ui.WRAP);
        Ui.space(overview, 8);
        diagram = Ui.column(activity);
        overview.addView(diagram, Ui.MATCH, Ui.WRAP);
        Ui.space(overview, 8);
        overview.addView(Ui.text(activity, "仅修改名称会保留已保存线路的具体路径；设置起终点、追加或移除途经点后自动更新。", 13, Ui.MUTED, false));
        Ui.space(overview, 8);
        preview = Ui.text(activity, "", 15, Ui.INK, false);
        overview.addView(preview);
        error = Ui.text(activity, "", 14, Ui.ALERT, true);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        overview.addView(error);
        root.addView(overview, Ui.MATCH, Ui.WRAP);
        Ui.space(root, 12);
        Button save = Ui.button(activity, "保存线路", true, this::save);
        if (existing == null) root.addView(save, Ui.MATCH, Ui.WRAP);
        else Ui.pairedButtons(root, Ui.button(activity, "删除线路", false, this::confirmDelete), save);
        content.addView(root, Ui.MATCH, Ui.WRAP);
        refresh();
        if (restored != null) {
            if (map.id().equals(restored.getString("map"))) {
                mapView.restoreViewport(restored.getBundle("viewport"));
            }
            Bundle state = restored;
            root.post(() -> {
                ScrollView scroll = enclosingScroll();
                if (scroll != null) scroll.scrollTo(0, state.getInt("scroll"));
                if (state.getBoolean("focus")) {
                    name.requestFocus();
                    int start = Math.min(name.length(), Math.max(0, state.getInt("selection")));
                    name.setSelection(start);
                }
            });
        }
    }

    Bundle saveDraft() {
        Bundle state = new Bundle();
        state.putString("existing", existing == null ? null : existing.id());
        state.putString("id", id);
        state.putString("name", name.getText().toString());
        state.putString("map", map.id());
        state.putString("origin", origin);
        state.putString("target", target);
        state.putBoolean("regenerate", regenerate);
        state.putStringArrayList("vias", new ArrayList<>(vias));
        if (mapView != null) state.putBundle("viewport", mapView.saveViewport());
        state.putBoolean("focus", name.hasFocus());
        state.putInt("selection", name.getSelectionStart());
        ScrollView scroll = enclosingScroll();
        if (scroll != null) state.putInt("scroll", scroll.getScrollY());
        return state;
    }

    void requestClose() {
        boolean changed = !initialName.equals(name.getText().toString()) || !initialMap.equals(map.id())
                || !Objects.equals(initialOrigin, origin) || !Objects.equals(initialTarget, target)
                || !initialVias.equals(vias) || regenerate;
        if (!changed) actions.cancel();
        else new AlertDialog.Builder(activity).setTitle("放弃更改？")
                .setMessage("尚未保存的线路设置将丢失。")
                .setNegativeButton("继续编辑", null)
                .setPositiveButton("放弃更改", (dialog, which) -> actions.cancel()).show();
    }

    private Button choice(LinearLayout parent, String label, Runnable action) {
        parent.addView(Ui.text(activity, label, 13, Ui.MUTED, true));
        Ui.space(parent, 4);
        Button button = Ui.button(activity, "", false, action);
        parent.addView(button, Ui.MATCH, Ui.WRAP);
        return button;
    }

    private void chooseMap() {
        String[] labels = new String[maps.size()];
        int selected = -1;
        for (int i = 0; i < maps.size(); i++) {
            labels[i] = maps.get(i).name();
            if (maps.get(i).id().equals(map.id())) selected = i;
        }
        new AlertDialog.Builder(activity).setTitle("选择来源线路图")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    RouteMap chosen = maps.get(which);
                    dialog.dismiss();
                    if (map.id().equals(chosen.id())) return;
                    new AlertDialog.Builder(activity).setTitle("切换线路图？")
                            .setMessage("将重新选择起终点和途经点，线路名称保留。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("切换", (d, w) -> {
                                map = chosen;
                                origin = null;
                                target = null;
                                vias.clear();
                                selectionChanged();
                            }).show();
                }).setNegativeButton("取消", null).show();
    }

    private String selectionLabel(String placeId) {
        if (placeId == null) return "未设置";
        return map.place(placeId) == null ? "地点已不存在" : map.placeLabel(placeId);
    }

    private String missingEndpointGuidance() {
        if (origin == null && target == null) return "请在图中点按地点，分别设为起点和终点。";
        return origin == null ? "请在图中点按地点并设为起点。" : "请在图中点按地点并设为终点。";
    }

    private void selectionChanged() {
        regenerate = true;
        refresh();
    }

    private void refresh() {
        mapButton.setText(map.name());
        StringBuilder selected = new StringBuilder("起点：").append(selectionLabel(origin))
                .append("\n终点：").append(selectionLabel(target)).append("\n途经点（按添加顺序）：");
        if (vias.isEmpty()) selected.append("未添加");
        else for (int i = 0; i < vias.size(); i++) {
            if (i > 0) selected.append(" → ");
            selected.append(i + 1).append(". ").append(selectionLabel(vias.get(i)));
        }
        selectionSummary.setText(selected.toString());
        if (mapView == null || diagram.getTag() != map) {
            diagram.removeAllViews();
            mapView = new RouteMapView(activity, map);
            mapView.setOnPlaceClickListener(this::onMapPlace);
            diagram.addView(mapView, Ui.MATCH, Ui.dp(activity, 340));
            diagram.setTag(map);
        }
        candidate = null;
        if (origin == null || target == null) {
            preview.setText(missingEndpointGuidance());
            error.setText("");
            error.setVisibility(View.GONE);
        } else try {
            RoutePath planned = RoutePlanner.resolve(map, existing, id, "线路预览", origin, target, vias, regenerate);
            MetroLine line = planned.toLine(map);
            StringBuilder stops = new StringBuilder("共 ").append(line.stationCount()).append(" 个地点 · ")
                    .append(line.stationCount() - 1).append(" 段\n");
            for (int i = 0; i < line.stationCount(); i++) {
                if (i > 0) stops.append(" → ");
                stops.append(line.stationLabel(i));
            }
            candidate = planned;
            preview.setText(stops.toString());
            error.setText("");
            error.setVisibility(View.GONE);
        } catch (IllegalArgumentException e) {
            preview.setText("当前选择暂时无法生成线路。请在图中重新设置起终点，或追加、移除途经点。");
            error.setText(e.getMessage());
            error.setVisibility(View.VISIBLE);
        }
        mapView.setRoute(candidate);
        mapView.setControlPlaces(origin, target, vias);
    }

    private void onMapPlace(String placeId) {
        String[] choices = vias.contains(placeId)
                ? new String[] {"设为起点", "设为终点", "追加途经点", "移除途经点"}
                : new String[] {"设为起点", "设为终点", "追加途经点"};
        new AlertDialog.Builder(activity).setTitle(map.placeLabel(placeId))
                .setItems(choices, (dialog, which) -> {
                    if (which == 3) {
                        removeVia(placeId);
                        return;
                    }
                    if (which == 0) origin = placeId;
                    else if (which == 1) target = placeId;
                    else vias.add(placeId);
                    selectionChanged();
                }).setNegativeButton("取消", null).show();
    }

    private void removeVia(String placeId) {
        List<Integer> occurrences = new ArrayList<>();
        for (int i = 0; i < vias.size(); i++) {
            if (placeId.equals(vias.get(i))) occurrences.add(i);
        }
        if (occurrences.isEmpty()) return;
        if (occurrences.size() == 1) {
            removeViaAt(occurrences.get(0));
            return;
        }
        String[] labels = new String[occurrences.size()];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = "途经点 " + (occurrences.get(i) + 1) + " · " + selectionLabel(placeId);
        }
        new AlertDialog.Builder(activity).setTitle("选择要移除的途经点")
                .setItems(labels, (dialog, which) -> removeViaAt(occurrences.get(which)))
                .setNegativeButton("取消", null).show();
    }

    private void removeViaAt(int index) {
        vias.remove(index);
        selectionChanged();
    }

    private void save() {
        String title = name.getText().toString();
        if (title.chars().allMatch(ch -> Character.isWhitespace(ch) || Character.isSpaceChar(ch))) {
            name.setError("请输入线路名称");
            name.requestFocus();
            return;
        }
        refresh();
        if (candidate == null) {
            if (origin == null || target == null) {
                error.setText("尚未保存线路。" + missingEndpointGuidance());
                error.setVisibility(View.VISIBLE);
            }
            return;
        }
        try {
            RoutePath route = new RoutePath(id, title, map.id(), candidate.placeIds(), candidate.linkIds(), vias);
            route.toLine(map);
            actions.save(route);
        } catch (IllegalArgumentException | IllegalStateException e) {
            error.setText(e.getMessage());
            error.setVisibility(View.VISIBLE);
        }
    }

    private void confirmDelete() {
        new AlertDialog.Builder(activity).setTitle("删除线路？")
                .setMessage("将删除「" + existing.name() + "」，其来源线路图仍然保留。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除线路", (dialog, which) -> actions.delete(existing.id())).show();
    }

    private RouteMap findMap(String mapId) {
        for (RouteMap item : maps) if (item.id().equals(mapId)) return item;
        return null;
    }

    private ScrollView enclosingScroll() {
        ViewParent parent = root.getParent();
        while (parent != null) {
            if (parent instanceof ScrollView scroll) return scroll;
            parent = parent.getParent();
        }
        return null;
    }
}
