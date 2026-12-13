package com.arrivalalert;

import android.hardware.Sensor;

import com.arrivalalert.core.InertialRideEstimator;
import com.arrivalalert.core.RideEstimator;
import com.arrivalalert.core.RidePlan;

enum ReminderStrategy {
    // Retain the identifier stored by earlier versions.
    INERTIAL("inertial_timetable", "加速度计识别",
            "用加速度计识别列车启停，无需填写区间用时。连续加速或减速至少 5 秒才确认，过滤短暂手机干扰。目标站前确认减速时振一次，停稳再振一次；媒体声音不通过手机扬声器播放时，才会语音报站。",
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
