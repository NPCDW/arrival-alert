package com.arrivalalert;

import static com.arrivalalert.ArrivalAlerts.Cue.APPROACHING;
import static com.arrivalalert.ArrivalAlerts.Cue.ARRIVED;
import static com.arrivalalert.ArrivalAlerts.Cue.NONE;
import static com.arrivalalert.core.RideEstimator.Phase.AT_STATION;
import static com.arrivalalert.core.RideEstimator.Phase.BRAKING;
import static com.arrivalalert.core.RideEstimator.Phase.CRUISING;
import static com.arrivalalert.core.RideEstimator.Phase.NEEDS_CALIBRATION;
import static com.arrivalalert.core.RideEstimator.Phase.WAITING;
import static com.arrivalalert.core.RidePlan.Direction.FORWARD;
import static com.arrivalalert.core.RidePlan.Direction.REVERSE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.arrivalalert.core.InertialRideEstimator;
import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.RideEstimator;
import com.arrivalalert.core.RideEstimator.Issue;
import com.arrivalalert.core.RideEstimator.Phase;
import com.arrivalalert.core.RideEstimator.Snapshot;
import com.arrivalalert.core.RidePlan;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public final class ArrivalAlertsTest {
    private final MetroLine line = new MetroLine("local", "地铁", Arrays.asList("西门", "中街", "东站"));

    @Test
    public void onlyTargetLegAlertsEvenWhenBrakingResumes() {
        ArrivalAlerts alerts = new ArrivalAlerts(new RidePlan(line, 0, FORWARD, 2));
        assertEquals(NONE, alerts.next(at(BRAKING, 0)));
        assertEquals(NONE, alerts.next(at(AT_STATION, 1)));
        assertEquals(NONE, alerts.next(at(CRUISING, 1)));
        assertEquals(APPROACHING, alerts.next(at(BRAKING, 1)));
        assertEquals(NONE, alerts.next(at(BRAKING, 1)));
        assertEquals(NONE, alerts.next(at(CRUISING, 1)));
        assertEquals(NONE, alerts.next(at(BRAKING, 1)));
        assertEquals(ARRIVED, alerts.next(at(Phase.ARRIVED, 2)));
        assertEquals(NONE, alerts.next(at(Phase.ARRIVED, 2)));
    }

    @Test
    public void reverseRideAlertsBeforeTheTargetNotBeforeIntermediateStations() {
        ArrivalAlerts alerts = new ArrivalAlerts(new RidePlan(line, 2, REVERSE, 0));
        assertEquals(NONE, alerts.next(at(BRAKING, 2)));
        assertEquals(NONE, alerts.next(at(WAITING, 1)));
        assertEquals(NONE, alerts.next(at(NEEDS_CALIBRATION, 1)));
        assertEquals(APPROACHING, alerts.next(at(BRAKING, 1)));
        assertEquals(ARRIVED, alerts.next(at(Phase.ARRIVED, 0)));
    }

    @Test
    public void calibratingToTargetOnlyDeliversArrival() {
        RidePlan plan = new RidePlan(line, 2, REVERSE, 0);
        RideEstimator estimator = new InertialRideEstimator(plan, 0);
        ArrivalAlerts alerts = new ArrivalAlerts(plan);
        assertEquals(NONE, alerts.next(estimator.calibrate(1, 500)));
        assertEquals(ARRIVED, alerts.next(estimator.calibrate(0, 1000)));
        assertEquals(NONE, alerts.next(estimator.tick(2000)));
    }

    @Test
    public void sustainedBrakeStillConfirmsArrivalAfterThePhoneVibrates() {
        RidePlan plan = new RidePlan(line, 0, FORWARD, 1);
        RideEstimator estimator = new InertialRideEstimator(plan, 0);
        ArrivalAlerts alerts = new ArrivalAlerts(plan);
        List<ArrivalAlerts.Cue> cues = new ArrayList<>();
        int motorSamplesSkipped = 0;
        estimator.confirmCruising(0);
        for (long ms = 0; ms < 13_000; ms += 40) {
            if (alerts.isMotorSample(ms)) {
                motorSamplesSkipped++;
                continue;
            }
            // Seven seconds leaves room for filtering before the five-second brake threshold.
            float x = ms >= 2_000 && ms < 9_000 ? -0.40f : 0f;
            ArrivalAlerts.Cue cue = alerts.next(estimator.accept(ms, x, 0, 9.81f));
            if (cue != NONE) cues.add(cue);
            if (cue == APPROACHING) alerts.startedApproachPulse(ms);
        }
        assertTrue(motorSamplesSkipped > 0);
        assertEquals(Arrays.asList(APPROACHING, ARRIVED), cues);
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
            assertEquals(NONE, alerts.next(sample));
        }
    }

    @Test
    public void motorWindowDoesNotDiscardReadingsQueuedBeforeThePulse() {
        ArrivalAlerts alerts = new ArrivalAlerts(new RidePlan(line, 0, FORWARD, 1));
        alerts.startedApproachPulse(12_300);
        assertFalse(alerts.isMotorSample(10_000));
        assertFalse(alerts.isMotorSample(12_299));
        assertTrue(alerts.isMotorSample(12_300));
        assertTrue(alerts.isMotorSample(12_400));
        assertFalse(alerts.isMotorSample(12_500));
    }

    @Test
    public void announcementUsesTheStationSuffixOnlyOnce() {
        assertEquals("西门站快到了", RideText.approaching("西门"));
        assertEquals("东站快到了", RideText.approaching("东站"));
    }

    private static Snapshot at(Phase phase, int index) {
        return new Snapshot(phase, Issue.NONE, index);
    }
}
