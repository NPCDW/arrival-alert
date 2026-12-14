package com.arrivalalert.core;

import static com.arrivalalert.core.RideEstimator.Issue.NONE;
import static com.arrivalalert.core.RideEstimator.Issue.PHONE_MOVED;
import static com.arrivalalert.core.RideEstimator.Issue.SENSOR_INTERRUPTED;
import static com.arrivalalert.core.RideEstimator.Phase.ARRIVED;
import static com.arrivalalert.core.RideEstimator.Phase.AT_STATION;
import static com.arrivalalert.core.RideEstimator.Phase.CRUISING;
import static com.arrivalalert.core.RideEstimator.Phase.NEEDS_CALIBRATION;
import static com.arrivalalert.core.RideEstimator.Phase.STARTING;
import static com.arrivalalert.core.RideEstimator.Phase.WAITING;
import static com.arrivalalert.core.RidePlan.Direction.FORWARD;
import static com.arrivalalert.core.RidePlan.Direction.REVERSE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.arrivalalert.core.RideEstimator.Issue;
import com.arrivalalert.core.RideEstimator.Motion;
import com.arrivalalert.core.RideEstimator.Phase;
import com.arrivalalert.core.RideEstimator.Snapshot;
import java.util.Arrays;
import java.util.function.DoubleUnaryOperator;
import org.junit.Test;

public final class InertialRideEstimatorTest {
    private static final long START = 9_000;

    @Test
    public void countsConsecutiveStopsAfterShortAndLongCruises() {
        MetroLine metroLine = line().withStationName(1, "");
        Trace trace = new Trace(new RidePlan(metroLine, 0, FORWARD, 3), true);
        Snapshot waiting = trace.estimator.snapshot();
        assertState(waiting, WAITING, NONE, 0);
        assertSame(waiting, trace.quiet(2_200));

        assertState(trace.pulse(6_000, 0.96), STARTING, NONE, 0);
        Snapshot cruising = trace.quiet(1_100);
        assertState(cruising, CRUISING, NONE, 0);
        assertState(trace.pulse(6_000, -0.96), AT_STATION, NONE, 1);
        Snapshot firstStop = trace.quiet(2_400);
        assertState(firstStop, AT_STATION, NONE, 1);
        assertState(cruising, CRUISING, NONE, 0);
        assertSame(firstStop, trace.quiet(100_000));

        assertState(trace.pulse(8_000, 0.96), STARTING, NONE, 1);
        assertState(trace.quiet(2_400), CRUISING, NONE, 1);
        // A small bias in otherwise quiet readings should not accumulate as speed gained.
        assertState(trace.samples(360_000, ignored -> 0.18, 0), CRUISING, NONE, 1);
        assertState(trace.pulse(8_000, -0.96), AT_STATION, NONE, 2);
        assertState(trace.quiet(2_400), AT_STATION, NONE, 2);
        Snapshot arrived = trace.ride(3_000, 6_000, 0.96);
        assertState(arrived, ARRIVED, NONE, 3);
        assertSame(arrived, trace.ride(3_000, 6_000, 0.96));
        assertSame(arrived, trace.estimator.tick(trace.now + 120_000));
        assertSame(arrived, trace.estimator.confirmCruising(trace.now + 120_000));
        assertSame(arrived, trace.estimator.calibrate(0, trace.now + 120_000));
        assertSame(arrived, trace.estimator.calibrate(3, trace.now + 120_000));
    }

    @Test
    public void reverseCountsBackwardWithOppositeRawHeadingAndJitter() {
        Trace trace = new Trace(new RidePlan(line(), 2, REVERSE, 0), true);
        trace.quiet(2_200);
        assertState(trace.ride(18_000, 7_000, -0.92), AT_STATION, NONE, 1);
        trace.quiet(800);
        assertState(trace.ride(3_000, 7_000, -0.92), ARRIVED, NONE, 0);
    }

    @Test
    public void motionUsesFilteredHorizontalAccelerationThenTheObservedTrainAxis() {
        Trace trace = new Trace(new RidePlan(line(), 2, REVERSE, 0), true);
        trace.tilt = Math.toRadians(18);
        assertNull(trace.estimator.motion(trace.now));
        trace.quiet(2_200);
        Motion waiting = trace.estimator.motion(trace.now);
        assertFalse(waiting.directional());
        assertEquals(0, waiting.acceleration(), 0.05);
        assertState(trace.samples(5_500, ignored -> -0.9, 0), STARTING, NONE, 2);
        assertEquals(0.9, trace.estimator.motion(trace.now).acceleration(), 0.05);
        trace.quiet(2_400);
        trace.samples(2_000, ignored -> 0, 0.9);
        Motion lateral = trace.estimator.motion(trace.now);
        assertEquals(0, lateral.acceleration(), 0.05);
        assertEquals(0, lateral.sustainedMs());
        trace.quiet(2_400);
        assertState(trace.samples(5_500, ignored -> 0.9, 0), AT_STATION, NONE, 1);
        assertEquals(-0.9, trace.estimator.motion(trace.now).acceleration(), 0.05);
        assertState(trace.quiet(1_200), AT_STATION, NONE, 1);
        Motion stopped = trace.estimator.motion(trace.now);
        assertTrue(stopped.directional()); // The next departure must follow the learned heading.
        assertEquals(0, stopped.sustainedMs());
        assertEquals(5_000, stopped.requiredMs());
    }

    @Test
    public void staleOrInterruptedMotionClearsWithoutAdvancingTheClock() {
        SteadyTrace trace = steadyTrace(0);
        trace.samples(2_000, -1.5f);
        Motion candidate = trace.estimator.motion(trace.now);
        assertEquals(candidate, trace.estimator.motion(trace.now + 250));
        assertNull(trace.estimator.motion(trace.now + 251));
        trace.now += 251;
        trace.estimator.accept(trace.now, -1.5f, 0, 9.81f);
        assertEquals(0, trace.estimator.motion(trace.now).sustainedMs());
        trace.now += 40;
        trace.estimator.accept(trace.now, Float.NaN, 0, 9.81f);
        assertNull(trace.estimator.motion(trace.now));
        trace.samples(1_000, -1.5f);
        trace.estimator.calibrate(0, trace.now);
        assertNull(trace.estimator.motion(trace.now));
        trace.quiet(1_500);
        trace.estimator.confirmCruising(trace.now);
        assertNull(trace.estimator.motion(trace.now));
        trace.samples(1_000, 1.5f);
        assertEquals(-1.5, trace.estimator.motion(trace.now).acceleration(), 0.02);
        assertState(trace.estimator.tick(trace.now + 2_501), NEEDS_CALIBRATION, SENSOR_INTERRUPTED, 0);
        assertNull(trace.estimator.motion(trace.now + 2_501));
        trace.estimator.calibrate(1, trace.now + 2_501);
        assertNull(trace.estimator.motion(trace.now + 2_501));
    }

    @Test
    public void startupWaitReacquiresAfterPhoneMovementAndSensorGaps() {
        Trace trace = new Trace(new RidePlan(line(), 1, FORWARD, 3), true);
        Snapshot waiting = trace.estimator.snapshot();
        trace.skip(25_000); // No samples have arrived yet.
        assertSame(waiting, trace.estimator.tick(trace.now));
        assertSame(waiting, trace.quiet(150_000));
        trace.shock = 6;
        assertSame(waiting, trace.quiet(2_000));
        trace.tilt = Math.toRadians(18);
        assertSame(waiting, trace.quiet(2_800));

        assertSame(waiting, trace.samples(720, ignored -> 0.92, 0));
        trace.skip(8_000); // This time no tick announced the gap before samples resume.
        trace.tilt = Math.toRadians(-18);
        assertSame(waiting, trace.quiet(50_000));
        assertState(trace.pulse(6_000, 0.94), STARTING, NONE, 1);
        assertState(trace.quiet(3_000), CRUISING, NONE, 1);
        assertState(trace.pulse(6_000, -0.94), AT_STATION, NONE, 2);
        assertState(trace.quiet(2_400), AT_STATION, NONE, 2);
    }

    @Test
    public void automaticWaitingNeverCountsQuietOrAnIsolatedPulse() {
        Trace trace = new Trace(new RidePlan(line(), 1, FORWARD, 3), true);
        Snapshot waiting = trace.estimator.snapshot();
        assertSame(waiting, trace.estimator.tick(START + 1_000));
        assertSame(waiting, trace.quiet(160_000));
        assertSame(waiting, trace.pulse(550, 1.04));
        assertSame(waiting, trace.quiet(8_000));

        // A first sustained pulse could be a departure or a brake if monitoring started mid-ride.
        Snapshot starting = trace.pulse(6_000, -0.95);
        assertState(starting, STARTING, NONE, 1);
        assertSame(starting, trace.estimator.confirmCruising(trace.now));
        Snapshot cruising = trace.quiet(3_000);
        assertState(cruising, CRUISING, NONE, 1);
        assertSame(cruising, trace.estimator.confirmCruising(trace.now));
        assertSame(cruising, trace.estimator.tick(trace.now + 500));
        assertSame(cruising, trace.quiet(240_000));
    }

    @Test
    public void continuousOppositeAccelerationCountsWithoutAnImpulseOrStopCheck() {
        Trace trace = new Trace(new RidePlan(line(), 0, FORWARD, 1), true);
        trace.quiet(2_200);
        trace.pulse(10_000, 0.96);
        trace.quiet(8_000);
        assertState(trace.samples(4_000, ignored -> 0, 0.71), CRUISING, NONE, 0);
        trace.quiet(3_000);
        assertState(trace.pulse(4_000, 0.75), CRUISING, NONE, 0);
        trace.quiet(3_000);
        assertState(trace.pulse(2_400, -0.80), CRUISING, NONE, 0);
        assertState(trace.quiet(2_400), CRUISING, NONE, 0);
        assertState(trace.pulse(2_400, -0.50), CRUISING, NONE, 0);
        assertState(trace.quiet(2_400), CRUISING, NONE, 0);
        assertState(trace.pulse(5_500, -0.20), ARRIVED, NONE, 1);
        assertSame(ARRIVED, trace.estimator.tick(trace.now + 120_000).phase());
    }

    @Test
    public void confirmedCruiseRejectsBriefAndIncoherentCandidatesButCountsGentleBraking() {
        Trace trace = new Trace(new RidePlan(line(), 0, FORWARD, 1), false);
        trace.quiet(2_200);
        Snapshot cruising = trace.estimator.confirmCruising(trace.now);
        assertState(cruising, CRUISING, NONE, 0);
        assertSame(cruising, trace.estimator.accept(trace.now - 20, 50f, 0f, 0f));
        assertSame(cruising, trace.quiet(180_000));
        assertSame(cruising, trace.pulse(550, -1.12));
        assertSame(cruising, trace.quiet(2_400));
        assertSame(cruising, trace.samples(3_500, ignored -> -0.89, 0));
        assertSame(cruising, trace.samples(3_500, ignored -> 0, 0.92));
        assertSame(cruising, trace.quiet(2_400));

        assertSame(cruising, trace.samples(1_480, ignored -> 0.40, 0));
        assertSame(cruising, trace.quiet(2_400));
        assertSame(cruising, trace.samples(3_000, ignored -> 0.25, 0));
        assertSame(cruising, trace.quiet(2_400));
        // The rejected candidate does not make its direction a constraint on a future brake.
        assertState(trace.pulse(6_000, -0.25), ARRIVED, NONE, 1);
        assertState(trace.quiet(2_400), ARRIVED, NONE, 1);
    }

    @Test
    public void canConfirmCruiseFromWaitingAndAtStationEvenIfBaselineNeedsReacquisition() {
        Trace trace = new Trace(new RidePlan(line(), 2, REVERSE, 0), true);
        trace.skip(22_000);
        Snapshot cruising = trace.estimator.confirmCruising(trace.now);
        assertState(cruising, CRUISING, NONE, 2);
        assertSame(cruising, trace.quiet(2_200));
        Snapshot firstStop = trace.pulse(6_000, 0.94);
        assertState(firstStop, AT_STATION, NONE, 1);
        trace.quiet(2_400);
        trace.skip(6_000);
        assertSame(firstStop, trace.estimator.tick(trace.now));

        Snapshot nextCruise = trace.estimator.confirmCruising(trace.now);
        assertState(nextCruise, CRUISING, NONE, 1);
        assertSame(nextCruise, trace.quiet(2_200));
        assertState(trace.pulse(6_000, 0.94), ARRIVED, NONE, 0);
    }

    @Test
    public void shortGapsAndReplayedSamplesDoNotCompleteDepartureEvidence() {
        Trace trace = new Trace(new RidePlan(line(), 0, FORWARD, 1), false);
        Snapshot waiting = trace.quiet(2_200);
        assertSame(waiting, trace.samples(4_000, ignored -> 0.92, 0));
        assertSame(waiting, trace.estimator.accept(trace.now - 160, 50f, 0f, 0f));
        trace.skip(700);
        assertSame(waiting, trace.samples(4_000, ignored -> 0.92, 0));
        assertState(trace.samples(1_200, ignored -> 0.92, 0), STARTING, NONE, 0);
    }

    @Test
    public void oneLongBrakeCountsOnlyOnceAndNextLegNeedsANewDeparture() {
        RideEstimator estimator = new InertialRideEstimator(new RidePlan(line(), 0, FORWARD, 2), 0);
        for (long ms = 0; ms < 2_000; ms += 40) estimator.accept(ms, 0, 0, 9.81f);
        for (long ms = 2_000; ms <= 7_000; ms += 40) estimator.accept(ms, 0.15f, 0, 9.81f);
        assertState(estimator.snapshot(), STARTING, NONE, 0);
        // No cruise or dwell between successive changes of acceleration.
        for (long ms = 7_040; ms <= 13_000; ms += 40) estimator.accept(ms, -0.06f, 0, 9.81f);
        Snapshot firstStop = estimator.snapshot();
        assertState(firstStop, AT_STATION, NONE, 1);
        for (long ms = 13_040; ms <= 25_000; ms += 40) {
            assertSame(firstStop, estimator.accept(ms, -0.06f, 0, 9.81f));
        }
        assertEquals(0, estimator.motion(25_000).sustainedMs());
        for (long ms = 25_040; ms <= 31_000; ms += 40) estimator.accept(ms, 0.15f, 0, 9.81f);
        assertState(estimator.snapshot(), STARTING, NONE, 1);
        for (long ms = 31_040; ms <= 37_000; ms += 40) estimator.accept(ms, -0.06f, 0, 9.81f);
        assertState(estimator.snapshot(), ARRIVED, NONE, 2);
    }

    @Test
    public void sensorLossFreezesUntilManualCalibrationThenReacquires() {
        Trace trace = new Trace(new RidePlan(line(), 0, FORWARD, 2), false);
        trace.quiet(2_200);
        trace.pulse(8_000, 0.94);
        Snapshot cruising = trace.quiet(2_400);
        assertState(cruising, CRUISING, NONE, 0);
        assertSame(cruising, trace.estimator.tick(trace.now + 500));
        assertSame(cruising, trace.estimator.accept(trace.now + 1_000, Float.NaN, 0f, 9.8f));
        Snapshot interrupted = trace.estimator.tick(trace.now + 2_600);
        assertState(interrupted, NEEDS_CALIBRATION, SENSOR_INTERRUPTED, 0);
        trace.skip(2_600);
        assertSame(interrupted, trace.ride(12_000, 8_000, 0.94));
        assertSame(interrupted, trace.estimator.confirmCruising(trace.now));
        assertThrows(IllegalArgumentException.class, () -> trace.estimator.calibrate(4, trace.now));
        assertSame(interrupted, trace.estimator.snapshot());

        Snapshot reset = trace.estimator.calibrate(1, trace.now);
        assertState(reset, WAITING, NONE, 1);
        assertSame(reset, trace.estimator.accept(trace.now - 100, 20f, 0f, 0f));
        trace.tilt = Math.toRadians(18);
        assertSame(reset, trace.quiet(45_000));
        assertState(trace.ride(3_000, 8_000, 0.94), ARRIVED, NONE, 2);
    }

    @Test
    public void activeTrackingDetectsAnInterruptionWithoutTicks() {
        Trace trace = new Trace(new RidePlan(line(), 0, FORWARD, 1), false);
        trace.quiet(2_200);
        assertState(trace.pulse(8_000, 0.94), STARTING, NONE, 0);
        trace.skip(2_600);
        assertState(trace.quiet(40), NEEDS_CALIBRATION, SENSOR_INTERRUPTED, 0);
    }

    @Test
    public void activeTrackingIgnoresBriefVibrationButFreezesForAPoseChange() {
        Trace trace = new Trace(new RidePlan(line(), 0, FORWARD, 2), false);
        trace.quiet(2_200);
        Snapshot cruising = trace.estimator.confirmCruising(trace.now);
        assertSame(cruising, trace.quiet(2_200));
        trace.shock = 6;
        assertSame(cruising, trace.quiet(2_000));
        trace.tilt = Math.toRadians(18);
        Snapshot moved = trace.quiet(1_500);
        assertState(moved, NEEDS_CALIBRATION, PHONE_MOVED, 0);
        assertSame(moved, trace.ride(3_000, 7_000, 0.90));
        assertSame(moved, trace.estimator.confirmCruising(trace.now));

        Snapshot arrived = trace.estimator.calibrate(2, trace.now);
        assertState(arrived, ARRIVED, NONE, 2);
        assertSame(arrived, trace.estimator.calibrate(2, trace.now));
        assertSame(arrived, trace.estimator.calibrate(1, trace.now));
        assertSame(arrived, trace.ride(3_000, 7_000, 0.90));
        assertSame(arrived, trace.estimator.tick(trace.now + 8_000));
    }

    @Test
    public void departureAndBothBrakePathsRequireFiveSecondsOfContinuousSamples() {
        for (int mode = 0; mode < 3; mode++) {
            for (long finalStep : new long[] {1, 2}) {
                SteadyTrace trace = steadyTrace(mode);
                Snapshot initial = trace.estimator.snapshot();
                float acceleration = mode == 0 ? 1.5f : -1.5f;
                assertSame(initial, trace.samples(40, acceleration)); // First directional sample starts the clock.
                assertSame(initial, trace.samples(4_999, acceleration));
                assertSame(initial, trace.estimator.tick(trace.now + finalStep));
                assertSame(initial, trace.estimator.accept(trace.now, 50f, 0f, 0f));
                assertSame(initial, trace.estimator.accept(trace.now - 40, 50f, 0f, 0f));
                Motion candidate = trace.estimator.motion(trace.now + finalStep);
                assertTrue(candidate.directional());
                assertEquals(acceleration, candidate.acceleration(), 0.001);
                assertEquals(4_999, candidate.sustainedMs());
                assertEquals(5_000, candidate.requiredMs());
                Phase expected = mode == 0 ? STARTING : ARRIVED;
                assertState(trace.samples(finalStep, acceleration), expected, NONE, mode == 0 ? 0 : 1);
                Motion confirmed = trace.estimator.motion(trace.now);
                if (mode == 0) {
                    assertEquals(acceleration, confirmed.acceleration(), 0.001);
                    assertEquals(5_000, confirmed.sustainedMs());
                    assertEquals(5_000, confirmed.requiredMs());
                }
            }
        }
    }

    @Test
    public void repeatedPhonePulsesSeparatedByQuietNeverStartOrCountAStop() {
        for (int mode = 0; mode < 3; mode++) {
            SteadyTrace trace = steadyTrace(mode);
            Snapshot initial = trace.estimator.snapshot();
            float acceleration = mode == 0 ? 1.5f : -1.5f;
            for (int pulse = 0; pulse < 3; pulse++) {
                assertSame(initial, trace.samples(4_000, acceleration));
                assertSame(initial, trace.quiet(2_400));
                assertEquals(0, trace.estimator.motion(trace.now).sustainedMs());
            }
            assertState(trace.samples(5_500, acceleration), mode == 0 ? STARTING : ARRIVED,
                    NONE, mode == 0 ? 0 : 1);
            if (mode != 0) {
                assertState(trace.quiet(2_400), ARRIVED, NONE, 1);
            }
        }
    }

    @Test
    public void directionChangesRestartDepartureAndBrakeCandidates() {
        for (int mode = 0; mode < 3; mode++) {
            SteadyTrace trace = steadyTrace(mode);
            Snapshot initial = trace.estimator.snapshot();
            float acceleration = mode == 0 ? 0.7f : -0.7f;
            assertSame(initial, trace.samples(4_000, acceleration));
            assertSame(initial, trace.samples(600, -acceleration));
            assertSame(initial, trace.samples(4_000, acceleration));
            assertState(trace.samples(1_600, acceleration), mode == 0 ? STARTING : ARRIVED, NONE, mode == 0 ? 0 : 1);
        }
    }

    @Test
    public void samplingGapsOnlyPreserveCandidatesWithinTheContinuityLimit() {
        for (int mode = 0; mode < 3; mode++) {
            for (long gap : new long[] {250, 251}) {
                SteadyTrace trace = steadyTrace(mode);
                Snapshot initial = trace.estimator.snapshot();
                float acceleration = mode == 0 ? 1.5f : -1.5f;
                assertSame(initial, trace.samples(40, acceleration));
                assertSame(initial, trace.samples(4_400, acceleration));
                trace.now += gap;
                assertSame(initial, trace.estimator.accept(trace.now, acceleration, 0f, 9.81f));
                Snapshot next = trace.samples(600, acceleration);
                if (gap == 250) {
                    assertState(next, mode == 0 ? STARTING : ARRIVED, NONE, mode == 0 ? 0 : 1);
                } else {
                    assertSame(initial, next);
                    assertSame(initial, trace.samples(4_399, acceleration));
                    assertState(trace.samples(1, acceleration), mode == 0 ? STARTING : ARRIVED, NONE, mode == 0 ? 0 : 1);
                }
            }
        }
    }

    @Test
    public void invalidReadingsRestartDepartureAndBrakeCandidates() {
        float[][] invalid = {{Float.NaN, 0f, 9.81f}, {0f, Float.POSITIVE_INFINITY, 9.81f},
                {0f, 0f, Float.NEGATIVE_INFINITY}};
        for (int mode = 0; mode < 3; mode++) {
            for (float[] sample : invalid) {
                SteadyTrace trace = steadyTrace(mode);
                Snapshot initial = trace.estimator.snapshot();
                float acceleration = mode == 0 ? 1.5f : -1.5f;
                assertSame(initial, trace.samples(40, acceleration));
                assertSame(initial, trace.samples(4_000, acceleration));
                trace.now += 40;
                assertSame(initial, trace.estimator.accept(trace.now, sample[0], sample[1], sample[2]));
                assertSame(initial, trace.samples(40, acceleration));
                assertSame(initial, trace.samples(4_999, acceleration));
                assertState(trace.samples(1, acceleration), mode == 0 ? STARTING : ARRIVED, NONE, mode == 0 ? 0 : 1);
            }
        }
    }

    private static SteadyTrace steadyTrace(int mode) {
        SteadyTrace trace = new SteadyTrace();
        if (mode == 1) {
            assertState(trace.estimator.confirmCruising(trace.now), CRUISING, NONE, 0);
        } else if (mode == 2) {
            assertState(trace.samples(5_500, 1.5f), STARTING, NONE, 0);
            assertState(trace.quiet(2_400), CRUISING, NONE, 0);
        }
        return trace;
    }

    private static MetroLine line() {
        return new MetroLine("local", "Test route", Arrays.asList("A", "B", "C", "D", "Outside"));
    }

    private static void assertState(Snapshot snapshot, Phase phase, Issue issue, int station) {
        assertEquals(phase, snapshot.phase());
        assertEquals(issue, snapshot.issue());
        assertEquals(station, snapshot.stationIndex());
    }

    /** Quiet baseline and constant motion for exact candidate timing without vibration or ramps. */
    private static final class SteadyTrace {
        final RideEstimator estimator = new InertialRideEstimator(new RidePlan(line(), 0, FORWARD, 1), START);
        long now = START;

        SteadyTrace() {
            estimator.accept(now, 0f, 0f, 9.81f);
            quiet(1_200);
        }

        Snapshot quiet(long duration) {
            return samples(duration, 0f);
        }

        Snapshot samples(long duration, float acceleration) {
            long end = now + duration;
            while (now < end) {
                now = Math.min(now + 40, end);
                estimator.accept(now, acceleration, 0f, 9.81f);
            }
            return estimator.snapshot();
        }
    }

    /** 25 Hz raw accelerometer including gravity, optional timestamp jitter and car vibration. */
    private static final class Trace {
        private static final int[] JITTER_MS = {32, 46, 41, 38, 43};
        private static final double GRAVITY = 9.80665;
        private static final double TRACK_X = 2 / Math.sqrt(5);
        private static final double TRACK_Y = 1 / Math.sqrt(5);
        private static final double CROSS_SCALE = 1 / (3 * Math.sqrt(5));

        final RideEstimator estimator;
        final boolean jitter;
        long now = START;
        long nextSample = START;
        int sample;
        double tilt;
        double shock;

        Trace(RidePlan plan, boolean jitter) {
            estimator = new InertialRideEstimator(plan, START);
            this.jitter = jitter;
        }

        Snapshot quiet(long duration) {
            return samples(duration, ignored -> 0, 0);
        }

        Snapshot pulse(long duration, double acceleration) {
            return samples(duration, ms -> acceleration * Math.min(1, Math.min(ms / 450, (duration - ms) / 500)), 0);
        }

        Snapshot ride(long coast, long pulse, double acceleration) {
            pulse(pulse, acceleration);
            quiet(coast);
            pulse(pulse, -acceleration);
            return quiet(2_400);
        }

        void skip(long duration) {
            now += duration;
            nextSample = now;
        }

        Snapshot samples(long duration, DoubleUnaryOperator acceleration, double lateral) {
            long end = now + duration;
            double cos = Math.cos(tilt);
            double sin = Math.sin(tilt);
            for (; nextSample < end; sample++) {
                double alongTrain = acceleration.applyAsDouble(nextSample - now)
                        + 0.05 * Math.sin(1.8 * sample) + 0.024 * Math.cos(0.71 * sample);
                double upTrain = GRAVITY + 0.17 * Math.sin(2.47 * sample) + 0.07 * Math.sin(0.35 * sample);
                double side = (lateral + 0.11 * Math.cos(2.123 * sample)) * CROSS_SCALE;
                double up = (upTrain * cos - alongTrain * sin) / 3;
                double track = upTrain * sin + alongTrain * cos;
                estimator.accept(nextSample, (float) (up + TRACK_X * track - 2 * side + shock),
                        (float) (-2 * up + TRACK_Y * track + 4 * side), (float) (2 * up + 5 * side));
                shock = 0;
                if (sample % 5 == 0) {
                    estimator.tick(nextSample + 11);
                }
                nextSample += jitter ? JITTER_MS[sample % JITTER_MS.length] : 40;
            }
            now = end;
            return estimator.snapshot();
        }
    }
}
