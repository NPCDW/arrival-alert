package com.arrivalalert;

import com.arrivalalert.core.RideEstimator.Phase;
import com.arrivalalert.core.RideEstimator.Snapshot;
import com.arrivalalert.core.RidePlan;

/** A confirmed brake and the station advance now share one sample. */
final class ArrivalAlerts {
    enum Cue { NONE, AUTOMATIC, MANUAL }

    private final RidePlan plan;
    private boolean delivered;

    ArrivalAlerts(RidePlan plan) {
        this.plan = plan;
    }

    Cue next(Snapshot sample, boolean calibrated) {
        if (delivered || sample.phase() != Phase.ARRIVED || sample.stationIndex() != plan.target()) {
            return Cue.NONE;
        }
        delivered = true;
        return calibrated ? Cue.MANUAL : Cue.AUTOMATIC;
    }
}
