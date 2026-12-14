package com.arrivalalert;

import android.hardware.Sensor;

import com.arrivalalert.core.InertialRideEstimator;
import com.arrivalalert.core.RideEstimator;
import com.arrivalalert.core.RidePlan;

enum ReminderStrategy {
    // Retain the identifier stored by earlier versions.
    INERTIAL("inertial_timetable", "加速度计识别",
            "连续加速 5 秒判定出站，连续减速 5 秒计入一站。到达提醒站时手机先短振再长振。连接耳机等外设且手机不外放时，可语音报站。",
            Sensor.TYPE_ACCELEROMETER, 40_000) {
        @Override
        RideEstimator newEstimator(RidePlan plan, long startedAtMs) {
            return new InertialRideEstimator(plan, startedAtMs);
        }
    };

    final String id;
    final String title;
    final String description;
    final int sensorType;
    final int samplePeriodMicros;

    ReminderStrategy(String id, String title, String description, int sensorType, int samplePeriodMicros) {
        this.id = id;
        this.title = title;
        this.description = description;
        this.sensorType = sensorType;
        this.samplePeriodMicros = samplePeriodMicros;
    }

    abstract RideEstimator newEstimator(RidePlan plan, long startedAtMs);

    static ReminderStrategy fromId(String id) {
        for (ReminderStrategy strategy : values()) {
            if (strategy.id.equals(id)) return strategy;
        }
        return null;
    }
}
