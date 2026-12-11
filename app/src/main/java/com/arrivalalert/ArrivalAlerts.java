package com.arrivalalert;

import com.arrivalalert.core.RideEstimator.Phase;
import com.arrivalalert.core.RideEstimator.Snapshot;
import com.arrivalalert.core.RidePlan;

/** Delivers each cue once in a ride, even if braking gives way to cruising and resumes. */
final class ArrivalAlerts {
    enum Cue { NONE, APPROACHING, ARRIVED }

    // At 25 Hz, the pulse and settling time must fit inside the estimator's 250 ms continuity gap.
    static final long APPROACH_PULSE_MS = 120;
    private static final long MOTOR_SETTLE_MS = 30;

    private final RidePlan plan;
    private Cue last = Cue.NONE;
    private long pulseStartMs = -1;

    ArrivalAlerts(RidePlan plan) {
        this.plan = plan;
    }

    void startedApproachPulse(long elapsedMs) {
        pulseStartMs = elapsedMs;
    }

    // Use sample time, not delivery time: older queued readings predate the phone's vibration.
    boolean isMotorSample(long sampleMs) {
        return pulseStartMs >= 0 && sampleMs >= pulseStartMs
                && sampleMs < pulseStartMs + APPROACH_PULSE_MS + MOTOR_SETTLE_MS;
    }

    Cue next(Snapshot sample) {
        if (last == Cue.ARRIVED) return Cue.NONE;
        if (sample.phase() == Phase.ARRIVED && sample.stationIndex() == plan.target()) {
            last = Cue.ARRIVED;
        } else if (last == Cue.NONE && sample.phase() == Phase.BRAKING
                && plan.remainingStops(sample.stationIndex()) == 1) {
            last = Cue.APPROACHING;
        } else {
            return Cue.NONE;
        }
        return last;
    }
}
