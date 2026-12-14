package com.arrivalalert;

import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.RideEstimator.Issue;
import com.arrivalalert.core.RideEstimator.Motion;
import com.arrivalalert.core.RideEstimator.Phase;
import com.arrivalalert.core.RidePlan.Direction;

import java.util.Locale;

final class RideText {
    static final String WAITING_ADVICE = "可能还在候车，也可能已在匀速行驶。等待不会改变站数。";
    static final String CONFIRM_CRUISING = "列车正在匀速行驶";

    private RideText() {}

    static String indexedStation(MetroLine line, int index) {
        return line.stationName(index).isEmpty()
                ? line.stationLabel(index)
                : line.stationName(index) + "（第 " + (index + 1) + " 站）";
    }

    static String arrival(String stationName) {
        return stationName + (stationName.endsWith("站") ? "到了" : "站到了");
    }

    static String direction(MetroLine line, Direction direction) {
        boolean forward = direction == Direction.FORWARD;
        return (forward ? "正向 · 往 " : "反向 · 往 ")
                + line.stationLabel(forward ? line.stationCount() - 1 : 0);
    }

    static String phase(Phase phase) {
        return switch (phase) {
            case WAITING -> "等待出发信号";
            case STARTING -> "地铁出发";
            case CRUISING -> "地铁行驶中";
            case AT_STATION -> "地铁已到站";
            case NEEDS_CALIBRATION -> "请校准当前站";
            case ARRIVED -> "到达提醒站";
        };
    }

    static String acceleration(Motion motion) {
        if (motion == null) return "加速度  —";
        double value = motion.acceleration();
        String label = motion.directional() ? "行进方向加速度" : "水平加速度";
        String number = Math.abs(value) < 0.005 ? "0.00"
                : String.format(Locale.ROOT, motion.directional() ? "%+.2f" : "%.2f", value);
        return label + "  " + number + " m/s²";
    }

    static String motionProgress(Phase phase, Motion motion) {
        if (motion == null) return "正在等待加速度数据";
        String label = switch (phase) {
            case WAITING, AT_STATION, STARTING -> "连续加速";
            case CRUISING -> "连续减速";
            case NEEDS_CALIBRATION, ARRIVED -> "";
        };
        // Truncate so 4,999 ms never reads as a completed five seconds.
        double seconds = (motion.sustainedMs() / 100) / 10.0;
        return String.format(Locale.ROOT, "%s  %.1f / %.1f 秒", label, seconds, motion.requiredMs() / 1_000.0);
    }

    static String issue(Issue issue) {
        return switch (issue) {
            case SENSOR_INTERRUPTED -> "加速度信号中断。站数未变。";
            case PHONE_MOVED -> "手机明显移动，无法确认列车状态。站数未变。";
            case NONE -> "请选择当前或最近经过的站。";
        };
    }
}
