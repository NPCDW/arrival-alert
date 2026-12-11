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
import com.arrivalalert.core.RidePlan;
import com.arrivalalert.core.RidePlan.Direction;

import java.util.List;

public final class MainActivity extends Activity {
    private static final int NOTIFICATION_REQUEST = 101;
    private static final String NOTIFICATION_ASKED = "notification_asked";

    private enum Screen { HOME, ROUTES, EDITOR, SETUP, RIDE, STOPS }

    private final RideMonitor.Listener rideListener = this::onRideChanged;
    private Screen screen = Screen.HOME;
    private LineStore lines;
    private ReminderStrategy strategy;
    private RideSetupView.Draft setupDraft;
    private String editingLineId;
    private boolean editorFromSetup;
    private LineEditor editor;
    private RideSetupView setup;
    private RideProgressView ride;
    private RideStopsView stops;
    private TextView accessText;
    private Button arrivalAccessButton;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        lines = new LineStore(this);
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
        } else if (strategy == null) {
            showHome();
        } else {
            switch (screen) {
                case EDITOR -> showEditor(lines.find(editingLineId), editorFromSetup, editorDraft);
                case SETUP -> showSetup();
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
    }

    @Override
    protected void onStop() {
        RideMonitor.removeListener(rideListener);
        super.onStop();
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
    }

    private Bundle restore(Bundle saved) {
        if (saved == null) return null;
        String savedScreen = saved.getString("screen", Screen.HOME.name());
        screen = "TIMETABLE".equals(savedScreen) ? Screen.STOPS : Screen.valueOf(savedScreen);
        strategy = ReminderStrategy.fromId(saved.getString("strategy"));
        String lineId = saved.getString("setup_line");
        if (lineId != null) {
            setupDraft = new RideSetupView.Draft(lineId);
            setupDraft.origin = saved.getInt("origin", 0);
            setupDraft.target = saved.getInt("target", -1);
            setupDraft.direction = Direction.valueOf(saved.getString("direction", Direction.FORWARD.name()));
        }
        editingLineId = saved.getString("editing_line");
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
        content.addView(Ui.text(this, "线路仅保存在此手机。", 14, Ui.MUTED, false));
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
        LinearLayout content = page(Screen.ROUTES, "我的地铁线路", "返回");
        addAccess(content);
        updateAccess();
        List<MetroLine> savedLines = lines.list();
        if (savedLines.isEmpty()) {
            LinearLayout empty = Ui.card(this);
            empty.addView(Ui.text(this, "还没有线路", 22, Ui.INK, true));
            Ui.space(empty, 5);
            empty.addView(Ui.text(this, "先按实际顺序添加站点。除需要提醒的站点外，其余站名都可以留空。",
                    15, Ui.MUTED, false));
            Ui.space(empty, 14);
            empty.addView(Ui.button(this, "新建线路", true, () -> showEditor(null, false, null)), Ui.MATCH, Ui.WRAP);
            content.addView(empty, Ui.MATCH, Ui.WRAP);
            return;
        }
        LinearLayout header = Ui.row(this);
        header.addView(Ui.text(this, "本地线路 · " + savedLines.size() + " 条", 16, Ui.INK, true),
                new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        header.addView(Ui.button(this, "＋ 新建线路", false, () -> showEditor(null, false, null)), Ui.WRAP, Ui.WRAP);
        content.addView(header, Ui.MATCH, Ui.WRAP);
        for (MetroLine line : savedLines) {
            Ui.space(content, 10);
            LinearLayout card = Ui.card(this);
            card.addView(Ui.badge(this, line.stationCount() + " 站", Ui.ACCENT, Ui.MINT), Ui.WRAP, Ui.WRAP);
            Ui.space(card, 4);
            card.addView(Ui.text(this, line.name(), 21, Ui.INK, true));
            card.addView(Ui.text(this, line.stationLabel(0) + "  ↔  " + line.stationLabel(line.stationCount() - 1),
                    15, Ui.MUTED, false));
            Ui.space(card, 10);
            card.addView(Ui.button(this, "查看线路图", false, () -> LineDiagram.show(this, line)), Ui.MATCH, Ui.WRAP);
            Ui.space(card, 8);
            Ui.pairedButtons(card, Ui.button(this, "编辑线路", false, () -> showEditor(line, false, null)),
                    Ui.button(this, "选用线路", true, () -> selectLine(line)));
            content.addView(card, Ui.MATCH, Ui.WRAP);
        }
    }

    private void showEditor(MetroLine line, boolean fromSetup, Bundle draft) {
        editingLineId = line == null ? null : line.id();
        editorFromSetup = fromSetup;
        LinearLayout content = page(Screen.EDITOR, line == null ? "新建线路" : "编辑线路", "返回");
        editor = new LineEditor(this, content, line, draft, new LineEditor.Actions() {
            @Override
            public void save(MetroLine saved) {
                lines.save(saved);
                toast("线路已保存");
                if (fromSetup) showSetup();
                else showRoutes();
            }

            @Override
            public void delete(String id) {
                lines.delete(id);
                if (setupDraft != null && setupDraft.lineId.equals(id)) setupDraft = null;
                toast("线路已删除");
                showRoutes();
            }

            @Override
            public void cancel() {
                if (fromSetup) showSetup();
                else showRoutes();
            }
        });
    }

    private void selectLine(MetroLine line) {
        if (setupDraft == null || !setupDraft.lineId.equals(line.id())) {
            setupDraft = new RideSetupView.Draft(line.id());
        }
        showSetup();
    }

    private void showSetup() {
        MetroLine line = setupDraft == null ? null : lines.find(setupDraft.lineId);
        if (line == null) {
            showRoutes();
            return;
        }
        LinearLayout content = page(Screen.SETUP, "设置行程", "返回");
        addAccess(content);
        setup = new RideSetupView(this, content, line, setupDraft, new RideSetupView.Actions() {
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
                lines.save(line.withStationName(index, name));
                showSetup();
            }

            @Override
            public void editLine() {
                showEditor(line, true, null);
            }
        });
        updateAccess();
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
        if (accessText == null || strategy == null) return;
        boolean sensorAvailable = ReminderAccess.hasSensor(this, strategy);
        if (setup != null) setup.setSensorAvailable(sensorAvailable);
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
        requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == NOTIFICATION_REQUEST) updateAccess();
    }

    private void onRideChanged(RideMonitor.State state) {
        if (state == null) return;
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
        if (state != null && state.mode == RideMonitor.Mode.FAILED && setupDraft != null) showSetup();
        else if (strategy != null) showRoutes();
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
            case EDITOR -> editor.requestClose();
            case SETUP -> showRoutes();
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
        View focus = getCurrentFocus();
        if (focus != null && (screen == Screen.EDITOR || screen == Screen.SETUP)) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
        screen = destination;
        editor = null;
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
