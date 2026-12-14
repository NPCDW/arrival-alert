package com.arrivalalert;

import static com.arrivalalert.ArrivalAlerts.Cue.AUTOMATIC;
import static com.arrivalalert.ArrivalAlerts.Cue.MANUAL;
import static com.arrivalalert.ArrivalAlerts.Cue.NONE;
import static com.arrivalalert.core.RideEstimator.Phase.ARRIVED;
import static com.arrivalalert.core.RideEstimator.Phase.AT_STATION;
import static com.arrivalalert.core.RideEstimator.Phase.CRUISING;
import static com.arrivalalert.core.RideEstimator.Phase.NEEDS_CALIBRATION;
import static com.arrivalalert.core.RidePlan.Direction.FORWARD;
import static com.arrivalalert.core.RidePlan.Direction.REVERSE;
import static org.junit.Assert.assertEquals;

import com.arrivalalert.core.InertialRideEstimator;
import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.RideEstimator;
import com.arrivalalert.core.RideEstimator.Issue;
import com.arrivalalert.core.RideEstimator.Phase;
import com.arrivalalert.core.RideEstimator.Snapshot;
import com.arrivalalert.core.RidePlan;

import java.util.Arrays;
import org.junit.Test;

public final class ArrivalAlertsTest {
    private final MetroLine line = new MetroLine("local", "地铁", Arrays.asList("西门", "中街", "东站"));

    @Test
    public void onlyTargetArrivalAlertsOnceInEitherDirection() {
        for (RidePlan plan : new RidePlan[] {new RidePlan(line, 0, FORWARD, 2), new RidePlan(line, 2, REVERSE, 0)}) {
            ArrivalAlerts alerts = new ArrivalAlerts(plan);
            assertEquals(NONE, alerts.next(at(AT_STATION, 1), false));
            assertEquals(NONE, alerts.next(at(CRUISING, 1), false));
            assertEquals(NONE, alerts.next(at(NEEDS_CALIBRATION, 1), false));
            assertEquals(AUTOMATIC, alerts.next(at(ARRIVED, plan.target()), false));
            assertEquals(NONE, alerts.next(at(ARRIVED, plan.target()), false));
            assertEquals(NONE, alerts.next(at(ARRIVED, plan.target()), true));
        }
    }

    @Test
    public void calibratingToTargetOnlyDeliversManualArrival() {
        RidePlan plan = new RidePlan(line, 2, REVERSE, 0);
        RideEstimator estimator = new InertialRideEstimator(plan, 0);
        ArrivalAlerts alerts = new ArrivalAlerts(plan);
        assertEquals(NONE, alerts.next(estimator.calibrate(1, 500), true));
        assertEquals(MANUAL, alerts.next(estimator.calibrate(0, 1000), true));
        assertEquals(NONE, alerts.next(estimator.tick(2000), false));
    }

    @Test
    public void fifthSecondOfBrakingBothCountsAndAlertsWithoutWaitingForAnotherSample() {
        RidePlan plan = new RidePlan(line, 0, FORWARD, 1);
        RideEstimator estimator = new InertialRideEstimator(plan, 0);
        ArrivalAlerts alerts = new ArrivalAlerts(plan);
        estimator.confirmCruising(0);
        for (long ms = 0; ms < 7_000; ms += 40) {
            Snapshot sample = estimator.accept(ms, ms < 2_000 ? 0 : -0.20f, 0, 9.81f);
            assertEquals(NONE, alerts.next(sample, false));
        }
        assertEquals(NONE, alerts.next(estimator.accept(6_999, -0.20f, 0, 9.81f), false));
        Snapshot arrival = estimator.accept(7_000, -0.20f, 0, 9.81f);
        assertEquals(ARRIVED, arrival.phase());
        assertEquals(1, arrival.stationIndex());
        assertEquals(AUTOMATIC, alerts.next(arrival, false));
        assertEquals(NONE, alerts.next(estimator.accept(7_040, -0.20f, 0, 9.81f), false));
    }

    @Test
    public void repeatedShortBrakesDoNotAlertOrCountStops() {
        RidePlan plan = new RidePlan(line, 0, FORWARD, 1);
        RideEstimator estimator = new InertialRideEstimator(plan, 0);
        ArrivalAlerts alerts = new ArrivalAlerts(plan);
        estimator.confirmCruising(0);
        for (long ms = 0; ms < 24_000; ms += 40) {
            // Three four-second brakes exceed five seconds only if separate signals accumulate.
            boolean braking = (ms >= 2_000 && ms < 6_000)
                    || (ms >= 9_000 && ms < 13_000)
                    || (ms >= 16_000 && ms < 20_000);
            Snapshot sample = estimator.accept(ms, braking ? -0.40f : 0f, 0, 9.81f);
            assertEquals(CRUISING, sample.phase());
            assertEquals(0, sample.stationIndex());
            assertEquals(NONE, alerts.next(sample, false));
        }
    }

    @Test
    public void announcementUsesTheStationSuffixOnlyOnce() {
        assertEquals("西门站到了", RideText.arrival("西门"));
        assertEquals("东站到了", RideText.arrival("东站"));
    }

    private static Snapshot at(Phase phase, int index) {
        return new Snapshot(phase, Issue.NONE, index);
    }
}
