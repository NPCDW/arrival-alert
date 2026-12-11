package com.arrivalalert;

import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.RideEstimator.Issue;
import com.arrivalalert.core.RideEstimator.Phase;
import com.arrivalalert.core.RidePlan.Direction;

final class RideText {
    static final String WAITING_ADVICE = "可能还在候车，也可能已在匀速行驶。等待不会改变站数。";
    static final String CONFIRM_CRUISING = "列车正在匀速行驶";

    private RideText() {}

    static String indexedStation(MetroLine line, int index) {
        return line.stationName(index).isEmpty()
                ? line.stationLabel(index)
                : line.stationName(index) + "（第 " + (index + 1) + " 站）";
    }

    static String approaching(String stationName) {
        return stationName + (stationName.endsWith("站") ? "快到了" : "站快到了");
    }

    static String direction(MetroLine line, Direction direction) {
        boolean forward = direction == Direction.FORWARD;
        return (forward ? "正向 · 往 " : "反向 · 往 ")
                + line.stationLabel(forward ? line.stationCount() - 1 : 0);
    }

    static String phase(Phase phase) {
        return switch (phase) {
            case WAITING -> "等待运动信号";
            case STARTING -> "检测到运动变化";
            case CRUISING -> "估算行驶中";
            case BRAKING -> "检测到减速信号";
            case AT_STATION -> "估算已停靠";
            case NEEDS_CALIBRATION -> "请校准当前站";
            case ARRIVED -> "到达提醒站";
        };
    }

    static String issue(Issue issue) {
        return switch (issue) {
            case SENSOR_INTERRUPTED -> "加速度信号中断。站数未变。";
            case PHONE_MOVED -> "手机明显移动，无法确认列车状态。站数未变。";
            case NONE -> "请选择当前或最近经过的站。";
        };
    }
}
