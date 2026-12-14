package com.arrivalalert;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.os.SystemClock;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.RideEstimator.Motion;
import com.arrivalalert.core.RideEstimator.Phase;
import com.arrivalalert.core.RidePlan;

final class RideProgressView {
    private final Activity activity;
    private final TextView phase;
    private final TextView headline;
    private final MotionPanel motionPanel;
    private final TextView position;
    private final TextView nextStation;
    private final TextView advice;
    private final ProgressBar progress;
    private final Button calibrate;
    private final Button confirmCruising;
    private final LinearLayout controls;
    private final Button done;
    private final RouteMapView mapView;

    RideProgressView(Activity activity, LinearLayout content, RideMonitor.State state,
                     Runnable onCalibrate, Runnable onStop, Runnable onBackground, Runnable onDone,
                     Runnable onCruising, Runnable onStops) {
        this.activity = activity;
        LinearLayout hero = Ui.column(activity);
        hero.setBackground(Ui.round(activity, Ui.HERO, 24, 0));
        int padding = Ui.dp(activity, 20);
        hero.setPadding(padding, padding, padding, padding);
        phase = Ui.badge(activity, "", Ui.HERO, Ui.HERO_TEXT);
        phase.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        hero.addView(phase, Ui.WRAP, Ui.WRAP);
        Ui.space(hero, 8);
        headline = Ui.text(activity, "", 32, Ui.WHITE, true);
        hero.addView(headline, Ui.MATCH, Ui.WRAP);
        Ui.space(hero, 4);
        hero.addView(Ui.text(activity, "提醒站 · " + state.plan.line().stationName(state.plan.target()),
                16, Ui.HERO_TEXT, false));
        motionPanel = new MotionPanel(activity);
        hero.addView(motionPanel, Ui.MATCH, Ui.WRAP);
        content.addView(hero, Ui.MATCH, Ui.WRAP);

        Ui.space(content, 12);
        LinearLayout track = Ui.card(activity);
        RidePlan plan = state.plan;
        MetroLine line = plan.line();
        track.addView(Ui.text(activity, line.name(), 18, Ui.INK, true));
        track.addView(Ui.text(activity, RideText.direction(line, plan.direction()), 14, Ui.MUTED, false));
        Ui.space(track, 10);
        progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(plan.stopsBetween());
        progress.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.BORDER));
        track.addView(progress, Ui.MATCH, Ui.dp(activity, 8));
        Ui.space(track, 12);
        position = Ui.text(activity, "", 16, Ui.INK, true);
        nextStation = Ui.text(activity, "", 14, Ui.MUTED, false);
        track.addView(position);
        Ui.space(track, 4);
        track.addView(nextStation);
        content.addView(track, Ui.MATCH, Ui.WRAP);
        mapView = RouteDiagramCard.add(activity, content, plan.map(), plan.route());

        advice = Ui.text(activity, "", 15, Ui.MUTED, false);
        int inset = Ui.dp(activity, 14);
        advice.setPadding(inset, inset, inset, inset);
        Ui.space(content, 12);
        content.addView(advice, Ui.MATCH, Ui.WRAP);

        confirmCruising = Ui.button(activity, RideText.CONFIRM_CRUISING, false, onCruising);
        LinearLayout.LayoutParams cruiseLayout = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        cruiseLayout.topMargin = Ui.dp(activity, 8);
        content.addView(confirmCruising, cruiseLayout);

        Ui.space(content, 12);
        content.addView(Ui.button(activity, "查看线路图与行程站序", false, onStops), Ui.MATCH, Ui.WRAP);

        controls = Ui.column(activity);
        Ui.space(controls, 12);
        calibrate = Ui.button(activity, "校准当前站", true, onCalibrate);
        controls.addView(calibrate, Ui.MATCH, Ui.WRAP);
        Ui.space(controls, 8);
        Ui.pairedButtons(controls, Ui.button(activity, "转到后台", false, onBackground),
                Ui.button(activity, "结束监测", false, onStop));
        content.addView(controls, Ui.MATCH, Ui.WRAP);
        done = Ui.button(activity, "返回线路", true, onDone);
        LinearLayout.LayoutParams doneLayout = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        doneLayout.topMargin = Ui.dp(activity, 12);
        content.addView(done, doneLayout);
        update(state);
    }

    void update(RideMonitor.State state) {
        RidePlan plan = state.plan;
        MetroLine line = plan.line();
        int station = state.sample == null ? plan.origin() : state.sample.stationIndex();
        if (mapView != null) mapView.setRide(plan, state.isActive() || state.mode == RideMonitor.Mode.ARRIVED ? station : -1);
        int remaining = plan.remainingStops(station);
        boolean running = state.mode == RideMonitor.Mode.RUNNING;
        boolean uncertain = running && state.sample.phase() == Phase.NEEDS_CALIBRATION;
        boolean problem = uncertain || state.mode == RideMonitor.Mode.FAILED;
        motionPanel.bind(running && !uncertain ? state : null);
        phase.setText(switch (state.mode) {
            case STARTING -> "正在准备监测";
            case RUNNING -> RideText.phase(state.sample.phase());
            case ARRIVED -> "监测已完成";
            case STOPPED -> "监测已结束";
            case FAILED -> "监测无法启动";
        });
        phase.setTextColor(problem ? Ui.ALERT : Ui.HERO);
        phase.setBackground(Ui.round(activity, problem ? Ui.ALERT_BG : Ui.HERO_TEXT, 20, 0));
        headline.setText(switch (state.mode) {
            case STARTING -> "准备监测";
            case RUNNING -> "还剩 " + remaining + " 站";
            case ARRIVED -> "到达提醒站";
            case STOPPED, FAILED -> "未在监测";
        });
        progress.setProgress(plan.stopsBetween() - remaining);
        progress.setContentDescription("行程进度：剩余 " + remaining + " 站");
        int positionLabel = state.mode == RideMonitor.Mode.ARRIVED ? R.string.ride_station_target : R.string.ride_station_current;
        position.setText(activity.getString(positionLabel, RideText.indexedStation(line, station)));
        if (remaining > 0) {
            int next = station + plan.direction().step();
            nextStation.setText(activity.getString(R.string.ride_station_next, RideText.indexedStation(line, next)));
            nextStation.setVisibility(View.VISIBLE);
        } else {
            nextStation.setVisibility(View.GONE);
        }
        String message = state.message;
        if (uncertain) message = RideText.issue(state.sample.issue()) + " 请校准当前或最近经过的站。";
        if (message == null) {
            message = switch (state.mode) {
                case STARTING -> "正在检查设备并启动后台监测。";
                case RUNNING -> state.sample.phase() == Phase.WAITING ? RideText.WAITING_ADVICE
                        : "保持手机平稳，可锁屏。估算可能有偏差，请留意车厢站牌或广播。";
                case ARRIVED -> "请留意下车。传感器监测已停止。";
                case STOPPED -> "已停止读取加速度计。";
                case FAILED -> "请核对设备权限与线路设置后重试。";
            };
        }
        advice.setText(message);
        advice.setTextColor(problem ? Ui.ALERT : Ui.MUTED);
        advice.setBackground(Ui.round(activity, problem ? Ui.ALERT_BG : Ui.MINT, 16, 0));
        confirmCruising.setVisibility(state.canConfirmCruising() ? View.VISIBLE : View.GONE);
        calibrate.setText(uncertain ? "现在校准站点" : "校准当前站");
        controls.setVisibility(running ? View.VISIBLE : View.GONE);
        done.setVisibility(state.isActive() ? View.GONE : View.VISIBLE);
    }

    /** Only poll the live reading while the ride page is visible. Phase changes still arrive immediately. */
    private static final class MotionPanel extends LinearLayout {
        private static final long REFRESH_MS = 200;
        private final TextView acceleration;
        private final TextView timing;
        private final Runnable refresh = this::refresh;
        private RideMonitor.State state;
        private boolean visible;

        MotionPanel(Activity activity) {
            super(activity);
            setOrientation(VERTICAL);
            Ui.space(this, 14);
            acceleration = Ui.text(activity, "", 18, Ui.WHITE, true);
            addView(acceleration, Ui.MATCH, Ui.WRAP);
            Ui.space(this, 4);
            timing = Ui.text(activity, "", 14, Ui.HERO_TEXT, false);
            addView(timing, Ui.MATCH, Ui.WRAP);
        }

        void bind(RideMonitor.State state) {
            this.state = state;
            setVisibility(state == null ? GONE : VISIBLE);
            refresh();
        }

        @Override
        public void onVisibilityAggregated(boolean isVisible) {
            super.onVisibilityAggregated(isVisible);
            visible = isVisible;
            refresh();
        }

        @Override
        protected void onDetachedFromWindow() {
            removeCallbacks(refresh);
            super.onDetachedFromWindow();
        }

        private void refresh() {
            removeCallbacks(refresh);
            if (!visible || state == null) return;
            Motion motion = state.motion(SystemClock.elapsedRealtime());
            String reading = RideText.acceleration(motion);
            String progress = RideText.motionProgress(state.sample.phase(), motion);
            if (!reading.contentEquals(acceleration.getText())) acceleration.setText(reading);
            if (!progress.contentEquals(timing.getText())) timing.setText(progress);
            postDelayed(refresh, REFRESH_MS);
        }
    }
}
