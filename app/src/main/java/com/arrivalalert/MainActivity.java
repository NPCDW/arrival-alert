package com.arrivalalert;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedDispatcher;

import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.QuickStartGate;
import com.arrivalalert.core.RidePlan;
import com.arrivalalert.core.RidePlan.Direction;
import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RoutePath;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

public final class MainActivity extends Activity {
    private static final int NOTIFICATION_REQUEST = 101;
    private static final String NOTIFICATION_ASKED = "notification_asked";

    private enum Screen { HOME, ROUTES, MAPS, EDITOR, MAP_EDITOR, SETUP, QUICK_START, RIDE, STOPS }

    private final RideMonitor.Listener rideListener = this::onRideChanged;
    private QuickStartGate quickStartGate = new QuickStartGate();
    private Screen screen = Screen.HOME;
    private Screen quickStartReturn = Screen.HOME;
    private String quickStartRouteId;
    private QuickStartStore quickStarts;
    private QuickStartSettingsView quickStartSettings;
    private AlertDialog quickStartDialog;
    private String quickStartPromptRouteId;
    private String pendingQuickRouteId;
    private boolean restoreQuickStartDialog;
    private LineStore lines;
    private ReminderStrategy strategy;
    private RideSetupView.Draft setupDraft;
    private String editingLineId;
    private String editingMapId;
    private boolean editorFromSetup;
    private RouteEditor editor;
    private RouteMapEditor mapEditor;
    private RideSetupView setup;
    private RideProgressView ride;
    private RideStopsView stops;
    private TextView accessText;
    private Button arrivalAccessButton;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        lines = new LineStore(this);
        quickStarts = new QuickStartStore(this);
        Object retained = getLastNonConfigurationInstance();
        if (retained instanceof QuickStartGate) quickStartGate = (QuickStartGate) retained;
        configureBars();
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::navigateBack);
        }
        Bundle editorDraft = restore(saved);
        if (saved == null && openNotificationDestination(getIntent())) return;
        RideMonitor.State current = RideMonitor.current();
        if (current != null && (current.isActive() || saved == null || screen == Screen.RIDE || screen == Screen.STOPS)) {
            if (screen == Screen.STOPS) showStops(current);
            else showRide(current);
        } else if (screen == Screen.QUICK_START) {
            showQuickStartSettings(saved == null ? null : saved.getBundle("quick_start_draft"));
        } else if (strategy == null) {
            showHome();
        } else {
            switch (screen) {
                case EDITOR -> showEditor(lines.findRoute(editingLineId), editorFromSetup, editorDraft);
                case MAP_EDITOR -> showMapEditor(lines.findMap(editingMapId), saved.getBundle("map_editor_draft"));
                case MAPS -> showMaps();
                case SETUP -> showSetup();
                case QUICK_START -> showQuickStartSettings(saved.getBundle("quick_start_draft"));
                case ROUTES, RIDE, STOPS -> showRoutes();
                case HOME -> showHome();
            }
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        RideMonitor.addListener(rideListener);
        onRideChanged(RideMonitor.current());
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateAccess();
        boolean check = quickStartGate.consumeCheck();
        if (restoreQuickStartDialog) {
            restoreQuickStartDialog = false;
            showQuickStartPrompt();
        } else if (check && pendingQuickRouteId == null) {
            showQuickStartPrompt();
        }
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return quickStartGate;
    }

    @Override
    protected void onStop() {
        RideMonitor.removeListener(rideListener);
        quickStartGate.stopped(isChangingConfigurations());
        if (!isChangingConfigurations()) dismissQuickStartPrompt();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        dismissQuickStartPrompt();
        if (quickStartSettings != null) quickStartSettings.close();
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (!openNotificationDestination(intent)) onRideChanged(RideMonitor.current());
    }

    private boolean openNotificationDestination(Intent intent) {
        String action = intent.getAction();
        boolean stopsTap = RideNotifications.ACTION_SHOW_STOPS.equals(action);
        if (!stopsTap && !RideNotifications.ACTION_SHOW_RIDE.equals(action)) return false;
        quickStartGate.skipOpening();
        dismissQuickStartPrompt();
        RideMonitor.State current = RideMonitor.current();
        if (current == null) return false;
        if (stopsTap && current.isActive()) {
            if (stops == null) showStops(current);
            else stops.update(current);
        } else if (ride == null) {
            showRide(current);
        } else {
            ride.update(current);
        }
        return true;
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("screen", screen.name());
        out.putString("quick_start_return", quickStartReturn.name());
        out.putString("quick_start_route", quickStartRouteId);
        out.putBoolean("quick_start_dialog", quickStartDialog != null);
        out.putString("quick_start_prompt_route", quickStartPromptRouteId);
        out.putString("pending_quick_route", pendingQuickRouteId);
        if (quickStartSettings != null) out.putBundle("quick_start_draft", quickStartSettings.saveDraft());
        if (strategy != null) out.putString("strategy", strategy.id);
        if (setupDraft != null) {
            out.putString("setup_line", setupDraft.lineId);
            out.putInt("origin", setupDraft.origin);
            out.putInt("target", setupDraft.target);
            out.putString("direction", setupDraft.direction.name());
        }
        if (editor != null) {
            out.putString("editing_line", editingLineId);
            out.putBoolean("editor_from_setup", editorFromSetup);
            out.putBundle("editor_draft", editor.saveDraft());
        }
        if (mapEditor != null) {
            out.putString("editing_map", editingMapId);
            out.putBundle("map_editor_draft", mapEditor.saveDraft());
        }
    }

    private Bundle restore(Bundle saved) {
        if (saved == null) return null;
        String savedScreen = saved.getString("screen", Screen.HOME.name());
        screen = "TIMETABLE".equals(savedScreen) ? Screen.STOPS : Screen.valueOf(savedScreen);
        quickStartReturn = "ROUTES".equals(saved.getString("quick_start_return")) ? Screen.ROUTES : Screen.HOME;
        quickStartRouteId = saved.getString("quick_start_route");
        restoreQuickStartDialog = saved.getBoolean("quick_start_dialog");
        quickStartPromptRouteId = saved.getString("quick_start_prompt_route");
        pendingQuickRouteId = saved.getString("pending_quick_route");
        if (pendingQuickRouteId != null) quickStartGate.openingSystemScreen();
        strategy = ReminderStrategy.fromId(saved.getString("strategy"));
        String lineId = saved.getString("setup_line");
        if (lineId != null) {
            setupDraft = new RideSetupView.Draft(lineId);
            setupDraft.origin = saved.getInt("origin", 0);
            setupDraft.target = saved.getInt("target", -1);
            setupDraft.direction = Direction.valueOf(saved.getString("direction", Direction.FORWARD.name()));
        }
        editingLineId = saved.getString("editing_line");
        editingMapId = saved.getString("editing_map");
        editorFromSetup = saved.getBoolean("editor_from_setup");
        return saved.getBundle("editor_draft");
    }

    private void showHome() {
        LinearLayout content = page(Screen.HOME, getString(R.string.app_name), null);
        LinearLayout hero = Ui.column(this);
        hero.setBackground(Ui.round(this, Ui.HERO, 24, 0));
        int padding = Ui.dp(this, 20);
        hero.setPadding(padding, padding, padding, padding);
        hero.addView(Ui.badge(this, "OFFLINE METRO", Ui.HERO, Ui.HERO_TEXT), Ui.WRAP, Ui.WRAP);
        Ui.space(hero, 9);
        hero.addView(Ui.text(this, "地铁到站提醒", 32, Ui.WHITE, true));
        Ui.space(hero, 4);
        hero.addView(Ui.text(this, "即使地铁里没有信号，也能在手机上估算到站并提醒下车。", 16, Ui.HERO_TEXT, false));
        content.addView(hero, Ui.MATCH, Ui.WRAP);

        Ui.space(content, 22);
        content.addView(Ui.text(this, "选择提醒方案", 20, Ui.INK, true));
        Ui.space(content, 10);
        for (ReminderStrategy option : ReminderStrategy.values()) {
            LinearLayout card = Ui.card(this);
            card.addView(Ui.badge(this, "无需定位", Ui.ACCENT, Ui.MINT), Ui.WRAP, Ui.WRAP);
            Ui.space(card, 6);
            card.addView(Ui.text(this, option.title, 20, Ui.INK, true));
            Ui.space(card, 4);
            card.addView(Ui.text(this, option.description, 15, Ui.MUTED, false));
            Ui.space(card, 14);
            card.addView(Ui.button(this, "使用此方案", true, () -> selectStrategy(option)), Ui.MATCH, Ui.WRAP);
            content.addView(card, Ui.MATCH, Ui.WRAP);
            Ui.space(content, 10);
        }
        content.addView(Ui.text(this, "线路图和线路仅保存在此手机。", 14, Ui.MUTED, false));
        Ui.space(content, 18);
        addAccess(content);
        updateAccess();
    }

    private void selectStrategy(ReminderStrategy selected) {
        strategy = selected;
        showRoutes();
        if (!wasNotificationAsked() && ReminderAccess.hasSensor(this, selected)
                && ReminderAccess.notificationPermissionMissing(this)) {
            requestNotificationPermission();
        }
    }

    private void showRoutes() {
        LinearLayout content = page(Screen.ROUTES, "我的线路", "返回");
        addLibraryTabs(content, false);
        if (showStorageProblem(content)) return;
        List<RoutePath> savedRoutes = lines.routes();
        if (savedRoutes.isEmpty()) {
            LinearLayout empty = Ui.card(this);
            empty.addView(Ui.text(this, "还没有线路", 22, Ui.INK, true));
            Ui.space(empty, 5);
            empty.addView(Ui.text(this, "选择一张线路图，设置起终点摘取线路。同一张图可以保存多条日常线路。",
                    15, Ui.MUTED, false));
            Ui.space(empty, 14);
            empty.addView(Ui.button(this, lines.maps().isEmpty() ? "新建线路图" : "从线路图摘取线路", true,
                    () -> showEditor(null, false, null)), Ui.MATCH, Ui.WRAP);
            content.addView(empty, Ui.MATCH, Ui.WRAP);
            return;
        }
        LinearLayout header = Ui.row(this);
        header.addView(Ui.text(this, "已保存 · " + savedRoutes.size() + " 条线路", 16, Ui.INK, true),
                new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        header.addView(Ui.button(this, "＋ 新建线路", false, () -> showEditor(null, false, null)), Ui.WRAP, Ui.WRAP);
        content.addView(header, Ui.MATCH, Ui.WRAP);
        for (RoutePath route : savedRoutes) {
            RouteMap map = lines.findMap(route.mapId());
            MetroLine line = route.toLine(map);
            Ui.space(content, 10);
            LinearLayout card = Ui.card(this);
            card.addView(Ui.badge(this, line.stationCount() + " 个地点", Ui.ACCENT, Ui.MINT), Ui.WRAP, Ui.WRAP);
            Ui.space(card, 4);
            card.addView(Ui.text(this, route.name(), 21, Ui.INK, true));
            Ui.space(card, 10);
            RouteMapView preview = new RouteMapView(this, map);
            preview.setRoute(route);
            card.addView(preview, Ui.MATCH, Ui.dp(this, 320));
            Ui.space(card, 8);
            Ui.pairedButtons(card, Ui.button(this, "编辑线路", false, () -> showEditor(route, false, null)),
                    Ui.button(this, "监测这条线路", true, () -> monitorRoute(route)));
            Ui.space(card, 8);
            card.addView(Ui.button(this, "快捷开始时段", false, () -> openQuickStartSettings(route.id())),
                    Ui.MATCH, Ui.WRAP);
            content.addView(card, Ui.MATCH, Ui.WRAP);
        }
    }

    private void openQuickStartSettings(String routeId) {
        quickStartReturn = screen == Screen.HOME ? Screen.HOME : Screen.ROUTES;
        quickStartRouteId = routeId;
        showQuickStartSettings(null);
    }

    private void showQuickStartSettings(Bundle draft) {
        LinearLayout content = page(Screen.QUICK_START, "快捷开始时段", "返回");
        quickStartSettings = new QuickStartSettingsView(this, content, quickStarts, lines, quickStartRouteId, draft);
    }

    private void showQuickStartPrompt() {
        if (isFinishing() || isDestroyed() || quickStartDialog != null
                || (screen != Screen.HOME && screen != Screen.ROUTES && screen != Screen.MAPS)
                || quickStarts.problem() != null || lines.problem() != null) return;
        RideMonitor.State current = RideMonitor.current();
        if (current != null && current.isActive()) return;
        Calendar now = Calendar.getInstance();
        List<String> matchingRouteIds = quickStarts.matchingRouteIds(
                now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE));
        List<RoutePath> available = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (String routeId : matchingRouteIds) {
            RoutePath route = lines.findRoute(routeId);
            if (route == null) continue;
            RouteMap map = lines.findMap(route.mapId());
            if (map == null) continue;
            try {
                MetroLine line = route.toLine(map);
                int target = line.stationCount() - 1;
                if (line.stationName(target).isEmpty()) continue;
                available.add(route);
                labels.add(route.name() + "\n" + line.stationLabel(0) + " → " + line.stationLabel(target));
            } catch (IllegalArgumentException ignored) {
                // A route must still be usable before it can be offered for quick start.
            }
        }
        if (available.isEmpty()) return;
        int[] chosen = {-1};
        AlertDialog.Builder prompt = new AlertDialog.Builder(this)
                .setNegativeButton("暂不监测", null);
        if (available.size() == 1) {
            chosen[0] = 0;
            quickStartPromptRouteId = available.get(0).id();
            prompt.setTitle("开始监测这条线路？")
                    .setMessage(labels.get(0) + "\n\n当前处于该线路的快捷开始时段，是否从起点开始监测？");
        } else {
            for (int i = 0; i < available.size(); i++) {
                if (available.get(i).id().equals(quickStartPromptRouteId)) chosen[0] = i;
            }
            prompt.setTitle("当前时段有多条线路 · 是否开始监测？")
                    .setSingleChoiceItems(labels.toArray(new String[0]), chosen[0], (dialog, which) -> {
                        chosen[0] = which;
                        quickStartPromptRouteId = available.get(which).id();
                        ((AlertDialog) dialog).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                    });
        }
        quickStartDialog = prompt.setPositiveButton("开始监测", (dialog, which) -> {
            if (chosen[0] >= 0) startQuickRoute(available.get(chosen[0]).id());
        }).create();
        quickStartDialog.setOnDismissListener(dialog -> {
            quickStartDialog = null;
            quickStartPromptRouteId = null;
        });
        quickStartDialog.show();
        quickStartDialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(chosen[0] >= 0);
    }

    private void dismissQuickStartPrompt() {
        if (quickStartDialog != null) quickStartDialog.dismiss();
    }

    private void startQuickRoute(String routeId) {
        RideMonitor.State current = RideMonitor.current();
        if (current != null && current.isActive()) {
            showRide(current);
            return;
        }
        RoutePath route = lines.findRoute(routeId);
        if (route == null) {
            toast("线路已不存在，请重新选择。");
            return;
        }
        if (strategy == null) strategy = ReminderStrategy.INERTIAL;
        if (!wasNotificationAsked() && ReminderAccess.hasSensor(this, strategy)
                && ReminderAccess.notificationPermissionMissing(this)) {
            pendingQuickRouteId = routeId;
            requestNotificationPermission();
            return;
        }
        monitorRoute(route);
    }

    private void addLibraryTabs(LinearLayout content, boolean mapsSelected) {
        Button routesTab = Ui.button(this, "我的线路", !mapsSelected, this::showRoutes);
        Button mapsTab = Ui.button(this, "线路图", mapsSelected, this::showMaps);
        Ui.pairedButtons(content, routesTab, mapsTab);
        Ui.space(content, 12);
    }

    private boolean showStorageProblem(LinearLayout content) {
        String problem = lines.problem();
        if (problem == null) return false;
        LinearLayout card = Ui.card(this);
        card.addView(Ui.text(this, "本地数据暂时无法使用", 20, Ui.ALERT, true));
        Ui.space(card, 8);
        card.addView(Ui.text(this, problem, 15, Ui.MUTED, false));
        content.addView(card, Ui.MATCH, Ui.WRAP);
        return true;
    }

    private void showMaps() {
        LinearLayout content = page(Screen.MAPS, "线路图", "返回");
        addLibraryTabs(content, true);
        if (showStorageProblem(content)) return;
        content.addView(Ui.text(this, "线路图保存固定的地点和连接。监测时保留完整图，并在其上突出所选线路。",
                15, Ui.MUTED, false));
        Ui.space(content, 12);
        content.addView(Ui.button(this, "＋ 新建线路图", true, () -> showMapEditor(null, null)), Ui.MATCH, Ui.WRAP);
        for (RouteMap map : lines.maps()) {
            Ui.space(content, 12);
            LinearLayout card = Ui.card(this);
            card.addView(Ui.text(this, map.name(), 22, Ui.INK, true));
            card.addView(Ui.text(this, map.places().size() + " 个地点 · " + map.links().size() + " 个连接",
                    14, Ui.MUTED, false));
            boolean builtIn = BuiltInMaps.isBuiltIn(map);
            if (builtIn) {
                card.addView(Ui.text(this, "北京轨道交通线网图 · 离线内置", 14, Ui.MUTED, false));
            }
            RouteMapView view = new RouteMapView(this, map);
            card.addView(view, Ui.MATCH, Ui.dp(this, 240));
            Ui.space(card, 8);
            Button viewMap = Ui.button(this, "查看完整线路图", false, () -> LineDiagram.show(this, map, null));
            Button extract = Ui.button(this, "摘取线路", true, () -> showEditor(null, false, null, map.id()));
            if (builtIn) {
                Ui.pairedButtons(card, viewMap, extract);
            } else {
                card.addView(viewMap, Ui.MATCH, Ui.WRAP);
                Ui.space(card, 8);
                Ui.pairedButtons(card, Ui.button(this, "编辑线路图", false, () -> showMapEditor(map, null)), extract);
            }
            content.addView(card, Ui.MATCH, Ui.WRAP);
        }
    }

    private void showMapEditor(RouteMap map, Bundle draft) {
        if (BuiltInMaps.isBuiltIn(map)) {
            toast("内置线路图为只读，可查看或摘取线路。");
            showMaps();
            return;
        }
        editingMapId = map == null ? null : map.id();
        LinearLayout content = page(Screen.MAP_EDITOR, map == null ? "新建线路图" : "编辑线路图", "返回");
        mapEditor = new RouteMapEditor(this, content, map, draft, new RouteMapEditor.Actions() {
            @Override
            public void save(RouteMap saved) {
                try {
                    lines.saveMap(saved);
                    toast("线路图已保存");
                    showMaps();
                } catch (IllegalArgumentException | IllegalStateException e) {
                    showDataError(e);
                }
            }

            @Override
            public void delete(String id) {
                try {
                    lines.deleteMap(id);
                    toast("线路图已删除");
                    showMaps();
                } catch (IllegalArgumentException | IllegalStateException e) {
                    showDataError(e);
                }
            }

            @Override
            public void cancel() {
                showMaps();
            }
        });
    }

    private void showEditor(RoutePath route, boolean fromSetup, Bundle draft) {
        showEditor(route, fromSetup, draft, null);
    }

    private void showEditor(RoutePath route, boolean fromSetup, Bundle draft, String preferredMap) {
        List<RouteMap> maps = new ArrayList<>(lines.maps());
        if (maps.isEmpty()) {
            showMapEditor(null, null);
            return;
        }
        if (preferredMap != null) {
            for (int i = 0; i < maps.size(); i++) {
                if (maps.get(i).id().equals(preferredMap)) {
                    maps.add(0, maps.remove(i));
                    break;
                }
            }
        }
        editingLineId = route == null ? null : route.id();
        editorFromSetup = fromSetup;
        LinearLayout content = page(Screen.EDITOR, route == null ? "新建线路" : "编辑线路", "返回");
        editor = new RouteEditor(this, content, maps, route, draft, new RouteEditor.Actions() {
            @Override
            public void save(RoutePath saved) {
                try {
                    lines.saveRoute(saved);
                    boolean pathChanged = route == null || !route.mapId().equals(saved.mapId())
                            || !route.placeIds().equals(saved.placeIds());
                    if (pathChanged && setupDraft != null && setupDraft.lineId.equals(saved.id())) {
                        setupDraft = new RideSetupView.Draft(saved.id());
                        setupDraft.target = saved.placeIds().size() - 1;
                    }
                    toast("线路已保存");
                    if (fromSetup) showSetup();
                    else showRoutes();
                } catch (IllegalArgumentException | IllegalStateException e) {
                    showDataError(e);
                }
            }

            @Override
            public void delete(String id) {
                try {
                    lines.deleteRoute(id);
                    if (setupDraft != null && setupDraft.lineId.equals(id)) setupDraft = null;
                    toast("线路已删除，来源线路图已保留");
                    showRoutes();
                } catch (IllegalArgumentException | IllegalStateException e) {
                    showDataError(e);
                }
            }

            @Override
            public void cancel() {
                if (fromSetup) showSetup();
                else showRoutes();
            }
        });
    }

    private void monitorRoute(RoutePath route) {
        RouteMap map = lines.findMap(route.mapId());
        if (map == null) {
            toast("线路图已不存在，请重新编辑线路。");
            return;
        }
        if (strategy == null) {
            showHome();
            return;
        }
        if (!ReminderAccess.hasSensor(this, strategy)) {
            updateAccess();
            toast("当前设备无法使用此提醒方案。");
            return;
        }
        try {
            MetroLine line = route.toLine(map);
            if (line.stationName(line.stationCount() - 1).isEmpty()) {
                new AlertDialog.Builder(this).setTitle("终点尚未命名")
                        .setMessage("末站将作为提醒站，需要先补全站名。请编辑来源线路图「" + map.name()
                                + "」，为「" + line.stationLabel(line.stationCount() - 1) + "」填写名称后再监测。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("编辑线路图", (dialog, which) -> showMapEditor(map, null)).show();
                return;
            }
            RidePlan plan = new RidePlan(map, route, 0, Direction.FORWARD,
                    line.stationCount() - 1);
            RideService.start(this, strategy, plan);
        } catch (IllegalArgumentException e) {
            toast("请先编辑线路：" + e.getMessage());
        }
    }

    private void showSetup() {
        RoutePath route = setupDraft == null ? null : lines.findRoute(setupDraft.lineId);
        RouteMap map = route == null ? null : lines.findMap(route.mapId());
        if (route == null || map == null) {
            showRoutes();
            return;
        }
        LinearLayout content = page(Screen.SETUP, "设置行程", "返回");
        setup = new RideSetupView(this, content, map, route, setupDraft, new RideSetupView.Actions() {
            @Override
            public void start(RidePlan plan) {
                if (!ReminderAccess.hasSensor(MainActivity.this, strategy)) {
                    updateAccess();
                    return;
                }
                RideService.start(MainActivity.this, strategy, plan);
            }

            @Override
            public void nameStation(int index, String name) {
                if (BuiltInMaps.isBuiltIn(map)) {
                    toast("内置线路图为只读，站名不可修改。");
                    return;
                }
                try {
                    lines.saveMap(map.withPlaceName(route.placeIds().get(index), name));
                    showSetup();
                } catch (IllegalArgumentException | IllegalStateException e) {
                    showDataError(e);
                }
            }

            @Override
            public void editLine() {
                showEditor(route, true, null);
            }
        });
        updateAccess();
    }

    private void showDataError(RuntimeException error) {
        new AlertDialog.Builder(this).setTitle("无法保存更改")
                .setMessage(error.getMessage()).setPositiveButton("知道了", null).show();
    }

    private void addAccess(LinearLayout content) {
        RideNotifications.ensureChannels(this);
        LinearLayout card = Ui.card(this);
        accessText = Ui.text(this, "", 14, Ui.MUTED, false);
        card.addView(accessText);
        Ui.space(card, 6);
        LinearLayout buttons = Ui.row(this);
        Button monitor = Ui.button(this, "常驻行程通知设置", false,
                () -> openChannelSettings(RideNotifications.MONITOR_CHANNEL));
        buttons.addView(monitor, new LinearLayout.LayoutParams(0, Ui.WRAP, 1.3f));
        arrivalAccessButton = Ui.button(this, "", false, this::openArrivalAccess);
        LinearLayout.LayoutParams arrivalLayout = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
        arrivalLayout.setMarginStart(Ui.dp(this, 8));
        buttons.addView(arrivalAccessButton, arrivalLayout);
        card.addView(buttons, Ui.MATCH, Ui.WRAP);
        content.addView(card, Ui.MATCH, Ui.WRAP);
        Ui.space(content, 12);
    }

    private void updateAccess() {
        boolean sensorAvailable = ReminderAccess.hasSensor(this,
                strategy == null ? ReminderStrategy.INERTIAL : strategy);
        if (setup != null) setup.setSensorAvailable(sensorAvailable);
        if (accessText == null) return;
        boolean appEnabled = ReminderAccess.appNotificationsEnabled(this);
        boolean monitor = appEnabled && ReminderAccess.channelEnabled(this, RideNotifications.MONITOR_CHANNEL);
        boolean arrival = appEnabled && ReminderAccess.channelEnabled(this, RideNotifications.ARRIVAL_CHANNEL);
        String summary = notificationSummary(appEnabled, monitor, arrival);
        accessText.setText(sensorAvailable ? summary : getString(R.string.notifications_without_sensor, summary));
        accessText.setTextColor(sensorAvailable && arrival ? Ui.MUTED : Ui.ALERT);
        arrivalAccessButton.setVisibility(arrival ? View.GONE : View.VISIBLE);
        if (!arrival) {
            arrivalAccessButton.setText(canRequestNotification() ? "允许通知" : appEnabled ? "到站卡片设置" : "应用通知设置");
        }
    }

    private String notificationSummary(boolean appEnabled, boolean monitor, boolean arrival) {
        String fallback = "到站仍会尝试震动；媒体声音不通过手机扬声器播放时，也可语音报站。";
        if (!appEnabled) return "系统未允许显示通知。若只想看到站卡片，请允许通知，再单独关闭「行程监测」。" + fallback;
        if (!arrival) return (monitor ? "点常驻通知可看站序。" : "常驻通知已关闭。")
                + "到站提醒渠道已关闭，无法显示到站卡片。" + fallback;
        return monitor ? "点常驻通知可看站序；单独关闭它不影响到站提醒。"
                : "常驻通知已关闭，可在应用内查看站序；到站提醒不受影响。";
    }

    private void openArrivalAccess() {
        if (canRequestNotification()) {
            requestNotificationPermission();
        } else if (ReminderAccess.appNotificationsEnabled(this)) {
            openChannelSettings(RideNotifications.ARRIVAL_CHANNEL);
        } else {
            openSettings(ReminderAccess.notificationSettings(this), ReminderAccess.appDetailsSettings(this));
        }
    }

    private void openChannelSettings(String channelId) {
        openSettings(ReminderAccess.channelSettings(this, channelId), ReminderAccess.notificationSettings(this),
                ReminderAccess.appDetailsSettings(this));
    }

    private void openSettings(Intent... choices) {
        for (Intent intent : choices) {
            try {
                startActivity(intent);
                quickStartGate.openingSystemScreen();
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // Some devices only expose the less specific Settings pages.
            }
        }
        toast("请在系统设置的应用列表中选择 " + getString(R.string.app_name) + "。");
    }

    private boolean canRequestNotification() {
        return ReminderAccess.notificationPermissionMissing(this)
                && (!wasNotificationAsked() || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS));
    }

    private boolean wasNotificationAsked() {
        return getPreferences(MODE_PRIVATE).getBoolean(NOTIFICATION_ASKED, false);
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return;
        getPreferences(MODE_PRIVATE).edit().putBoolean(NOTIFICATION_ASKED, true).apply();
        quickStartGate.openingSystemScreen();
        requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == NOTIFICATION_REQUEST) {
            updateAccess();
            if (pendingQuickRouteId != null) {
                String routeId = pendingQuickRouteId;
                pendingQuickRouteId = null;
                startQuickRoute(routeId);
            }
        }
    }

    private void onRideChanged(RideMonitor.State state) {
        if (state == null) return;
        if (state.isActive()) dismissQuickStartPrompt();
        if (stops != null) stops.update(state);
        else if (ride != null) ride.update(state);
        else if (state.isActive() || screen == Screen.RIDE) showRide(state);
    }

    private void showRide(RideMonitor.State state) {
        if (state.strategy != null) strategy = state.strategy;
        LinearLayout content = page(Screen.RIDE, "行程监测", "返回");
        ride = new RideProgressView(this, content, state, this::showCalibration, this::askStop,
                () -> moveTaskToBack(true), this::leaveRide, this::confirmCruising, this::openStops);
    }

    private void openStops() {
        RideMonitor.State state = RideMonitor.current();
        if (state != null) showStops(state);
    }

    private void showStops(RideMonitor.State state) {
        if (state.strategy != null) strategy = state.strategy;
        LinearLayout content = page(Screen.STOPS, "行程站序", "行程");
        stops = new RideStopsView(this, content, state, this::showCalibration, this::confirmCruising);
    }

    private void confirmCruising() {
        RideMonitor.State state = RideMonitor.current();
        if (state == null || !state.canConfirmCruising()) return;
        if (!RideService.requestCruising(this)) toast("未能切换到行驶中，请重试。");
    }

    private void showCalibration() {
        RideMonitor.State state = RideMonitor.current();
        if (state == null || state.mode != RideMonitor.Mode.RUNNING) return;
        RidePlan plan = state.plan;
        String[] names = new String[plan.stopsBetween() + 1];
        for (int i = 0; i < names.length; i++) {
            int index = plan.origin() + i * plan.direction().step();
            names[i] = RideText.indexedStation(plan.line(), index)
                    + (index == plan.target() ? " · 确认后结束监测" : "");
        }
        int[] chosen = {Math.abs(state.sample.stationIndex() - plan.origin())};
        new AlertDialog.Builder(this).setTitle("选择当前或最近经过的站")
                .setSingleChoiceItems(names, chosen[0], (dialog, which) -> chosen[0] = which)
                .setNegativeButton("取消", null)
                .setPositiveButton("确认站点", (dialog, which) -> {
                    RideMonitor.State latest = RideMonitor.current();
                    if (latest == null || latest.plan != plan || latest.mode != RideMonitor.Mode.RUNNING) return;
                    int station = plan.origin() + chosen[0] * plan.direction().step();
                    if (!RideService.requestCalibration(this, station)) toast("校准未送达，请重试。");
                }).show();
    }

    private void askStop() {
        new AlertDialog.Builder(this).setTitle("结束本次监测？")
                .setMessage("结束后不再为本次行程发送到站提醒。")
                .setNegativeButton("继续监测", null)
                .setPositiveButton("结束监测", (dialog, which) -> {
                    RideMonitor.State latest = RideMonitor.current();
                    if (latest != null && latest.isActive() && !RideService.requestStop(this)) {
                        toast("结束请求未送达，请重试。");
                    }
                }).show();
    }

    private void leaveRide() {
        RideMonitor.State state = RideMonitor.current();
        if (state != null && state.isActive()) {
            moveTaskToBack(true);
            return;
        }
        RideMonitor.publish(null);
        if (state != null && state.mode == RideMonitor.Mode.ARRIVED) RideNotifications.clearArrival(this);
        if (strategy != null) showRoutes();
        else showHome();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        navigateBack();
    }

    private void navigateBack() {
        switch (screen) {
            case HOME -> finish();
            case ROUTES -> showHome();
            case MAPS -> showRoutes();
            case EDITOR -> editor.requestClose();
            case MAP_EDITOR -> mapEditor.requestClose();
            case SETUP -> showRoutes();
            case QUICK_START -> {
                if (quickStartReturn == Screen.HOME || strategy == null) showHome();
                else showRoutes();
            }
            case RIDE -> leaveRide();
            case STOPS -> {
                RideMonitor.State state = RideMonitor.current();
                if (state != null) showRide(state);
                else if (strategy != null) showRoutes();
                else showHome();
            }
        }
    }

    private LinearLayout page(Screen destination, String title, String backLabel) {
        dismissQuickStartPrompt();
        if (quickStartSettings != null) {
            quickStartSettings.close();
            quickStartSettings = null;
        }
        View focus = getCurrentFocus();
        if (focus != null && (screen == Screen.EDITOR || screen == Screen.MAP_EDITOR || screen == Screen.SETUP)) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
        screen = destination;
        editor = null;
        mapEditor = null;
        setup = null;
        ride = null;
        stops = null;
        accessText = null;
        arrivalAccessButton = null;

        int margin = Ui.dp(this, Math.max(18, (getResources().getConfiguration().screenWidthDp - 660) / 2));
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.PAPER);
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets keyboard = insets.getInsets(WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, keyboard.bottom));
                return WindowInsets.CONSUMED;
            });
        }
        LinearLayout top = Ui.row(this);
        top.setPadding(margin, Ui.dp(this, 6), margin, Ui.dp(this, 4));
        if (backLabel != null) {
            top.addView(Ui.button(this, "‹ " + backLabel, false, this::navigateBack), Ui.WRAP, Ui.WRAP);
        } else {
            ImageView mark = new ImageView(this);
            mark.setImageResource(R.drawable.ic_launcher);
            mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            top.addView(mark, Ui.dp(this, 36), Ui.dp(this, 36));
            top.setMinimumHeight(Ui.dp(this, 50));
        }
        TextView heading = Ui.text(this, title, 20, Ui.INK, true);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        LinearLayout.LayoutParams headingLayout = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
        headingLayout.setMarginStart(Ui.dp(this, 12));
        top.addView(heading, headingLayout);
        root.addView(top, Ui.MATCH, Ui.WRAP);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = Ui.column(this);
        body.setFocusableInTouchMode(true);
        body.setPadding(margin, Ui.dp(this, 10), margin, Ui.dp(this, 24));
        scroll.addView(body, Ui.MATCH, Ui.WRAP);
        root.addView(scroll, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));
        setContentView(root);
        body.requestFocus();
        root.requestApplyInsets();
        return body;
    }

    private void configureBars() {
        if (Build.VERSION.SDK_INT < 30) return;
        Window window = getWindow();
        window.setDecorFitsSystemWindows(false);
        if (Build.VERSION.SDK_INT < 35) {
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
        }
        window.setNavigationBarContrastEnforced(false);
    }

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (Build.VERSION.SDK_INT < 30) return;
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller != null) {
            int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            controller.setSystemBarsAppearance(lightBars, lightBars);
        }
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
