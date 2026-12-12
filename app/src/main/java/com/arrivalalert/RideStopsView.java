package com.arrivalalert;

import android.app.Activity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.RideEstimator.Phase;
import com.arrivalalert.core.RideEstimator.Snapshot;
import com.arrivalalert.core.RidePlan;

final class RideStopsView {
    private final Activity activity;
    private final RidePlan plan;
    private final TextView status;
    private final TextView message;
    private final TextView position;
    private final Button calibrate;
    private final Button confirmCruising;
    private final TextView[] markers;
    private final RouteMapView mapView;
    private int lastStation = -1;
    private int lastNext = -1;

    RideStopsView(Activity activity, LinearLayout content, RideMonitor.State state,
                  Runnable onCalibrate, Runnable onCruising) {
        this.activity = activity;
        plan = state.plan;
        MetroLine line = plan.line();
        markers = new TextView[line.stationCount()];

        LinearLayout summary = Ui.card(activity);
        summary.addView(Ui.text(activity, line.name(), 22, Ui.INK, true));
        summary.addView(Ui.text(activity, RideText.direction(line, plan.direction()), 14, Ui.MUTED, false));
        Ui.space(summary, 8);
        status = Ui.text(activity, "", 15, Ui.ACCENT, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        summary.addView(status);
        message = Ui.text(activity, "", 14, Ui.MUTED, false);
        summary.addView(message);
        position = Ui.text(activity, "", 15, Ui.INK, false);
        position.setVisibility(View.GONE);
        LinearLayout.LayoutParams positionLayout = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        positionLayout.topMargin = Ui.dp(activity, 8);
        summary.addView(position, positionLayout);
        confirmCruising = Ui.button(activity, RideText.CONFIRM_CRUISING, false, onCruising);
        addAction(summary, confirmCruising);
        calibrate = Ui.button(activity, "校准当前站", true, onCalibrate);
        addAction(summary, calibrate);
        content.addView(summary, Ui.MATCH, Ui.WRAP);
        mapView = RouteDiagramCard.add(activity, content, plan.map(), plan.route());

        Ui.space(content, 12);
        LinearLayout stops = Ui.card(activity);
        stops.addView(Ui.text(activity, "按乘车方向排列", 18, Ui.INK, true));
        Ui.space(stops, 6);
        for (int stop = 0; stop <= plan.stopsBetween(); stop++) {
            if (stop > 0) {
                View divider = new View(activity);
                divider.setBackgroundColor(Ui.BORDER);
                stops.addView(divider, Ui.MATCH, Ui.dp(activity, 1));
            }
            addStation(stops, plan.origin() + stop * plan.direction().step());
        }
        content.addView(stops, Ui.MATCH, Ui.WRAP);
        update(state);
    }

    void update(RideMonitor.State state) {
        Snapshot sample = state.sample;
        boolean running = state.mode == RideMonitor.Mode.RUNNING;
        boolean needsCalibration = running && sample.phase() == Phase.NEEDS_CALIBRATION;
        boolean problem = needsCalibration || state.mode == RideMonitor.Mode.FAILED;
        String phase = switch (state.mode) {
            case STARTING -> "正在准备监测";
            case RUNNING -> RideText.phase(sample.phase());
            case ARRIVED -> RideText.phase(Phase.ARRIVED);
            case STOPPED -> "监测已结束";
            case FAILED -> "监测无法启动";
        };
        if (!phase.contentEquals(status.getText())) status.setText(phase);
        status.setTextColor(problem ? Ui.ALERT : Ui.ACCENT);
        String detail = state.message;
        if (needsCalibration) detail = RideText.issue(sample.issue());
        else if (running && sample.phase() == Phase.WAITING) detail = RideText.WAITING_ADVICE;
        message.setText(detail);
        message.setTextColor(problem ? Ui.ALERT : Ui.MUTED);
        message.setVisibility(detail == null || detail.isEmpty() ? View.GONE : View.VISIBLE);
        confirmCruising.setVisibility(state.canConfirmCruising() ? View.VISIBLE : View.GONE);
        calibrate.setVisibility(running ? View.VISIBLE : View.GONE);

        int station = sample == null ? plan.origin() : sample.stationIndex();
        if ((!state.isActive() && state.mode != RideMonitor.Mode.ARRIVED) || !plan.containsStation(station)) station = -1;
        if (mapView != null) mapView.setRide(plan, station);
        int next = station >= 0 && station != plan.target() ? station + plan.direction().step() : -1;
        updateStations(station, next);
    }

    private void addAction(LinearLayout summary, Button button) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        layout.topMargin = Ui.dp(activity, 8);
        summary.addView(button, layout);
    }

    private void addStation(LinearLayout stops, int index) {
        LinearLayout row = Ui.column(activity);
        int padding = Ui.dp(activity, 10);
        row.setPadding(0, padding, 0, padding);
        String name = RideText.indexedStation(plan.line(), index);
        if (index == plan.origin()) name = "起始站 · " + name;
        else if (index == plan.target()) name = activity.getString(R.string.ride_station_target, name);
        row.addView(Ui.text(activity, name, 16, Ui.INK, true));
        TextView marker = Ui.badge(activity, "", Ui.ACCENT, Ui.MINT);
        marker.setVisibility(View.GONE);
        row.addView(marker, Ui.WRAP, Ui.WRAP);
        markers[index] = marker;
        stops.addView(row, Ui.MATCH, Ui.WRAP);
    }

    private void updateStations(int station, int next) {
        if (station == lastStation && next == lastNext) return;
        mark(lastStation, null);
        mark(lastNext, null);
        position.setVisibility(station < 0 ? View.GONE : View.VISIBLE);
        if (station >= 0) {
            MetroLine line = plan.line();
            String label = activity.getString(R.string.ride_station_current, RideText.indexedStation(line, station));
            if (next >= 0) {
                label += "\n" + activity.getString(R.string.ride_station_next, RideText.indexedStation(line, next));
            }
            position.setText(label);
            mark(station, "最近估算站");
            mark(next, "下一站");
        }
        lastStation = station;
        lastNext = next;
    }

    private void mark(int index, String label) {
        if (index < 0) return;
        TextView marker = markers[index];
        marker.setText(label);
        marker.setVisibility(label == null ? View.GONE : View.VISIBLE);
    }
}
