package com.arrivalalert.core;

/**
 * Estimates stops from a departure, braking, and quiet samples (or just braking and quiet
 * after the rider confirms cruising). An accelerometer cannot distinguish steady motion from
 * standing still, or a station stop from an identical stop in a tunnel. Keep the phone still
 * relative to the train; obvious disruptions during active tracking require station calibration.
 */
public final class InertialRideEstimator implements RideEstimator {
    private static final long UNSET = -1L;
    private static final long BASELINE_MS = 1_200;
    private static final long CONTINUITY_GAP_MS = 250;
    private static final long SENSOR_GAP_MS = 2_500;
    private static final double FILTER_MS = 175;

    private static final double DEPART_ACCEL = 0.34;
    private static final long DEPART_MS = 5_000;
    private static final double EASE_ACCEL = 0.18;
    private static final long EASE_MS = 650;
    private static final double BRAKE_ACCEL = 0.32;
    private static final long BRAKE_MS = 5_000;
    private static final long LOST_BRAKE_MS = 1_000;
    private static final double CANDIDATE_ALIGNMENT = 0.78;
    private static final double BRAKE_ALIGNMENT = 0.65;
    private static final double QUIET_HORIZONTAL = 0.21;
    private static final double QUIET_VERTICAL = 0.40;
    private static final long QUIET_STOP_MS = 1_700;
    private static final double IMPULSE_ACCEL = 0.16;
    private static final double MIN_BRAKE_IMPULSE = 0.55;
    private static final double MIN_BRAKE_FRACTION = 0.50;

    private static final double GRAVITY_MIN = 9.0;
    private static final double GRAVITY_MAX = 10.6;
    private static final double BASELINE_SPREAD = 0.42;
    private static final double PHONE_JUMP = 1.8;
    private static final double PHONE_DISPLACEMENT = 1.0;
    private static final long PHONE_JUMP_HOLD_MS = 450;
    private static final double PHONE_HORIZONTAL = 2.15;
    private static final double PHONE_VERTICAL = 0.95;
    private static final long PHONE_EXCURSION_MS = 500;

    private final RidePlan plan;
    private Snapshot state;
    private long epochMs;
    private long latestMs;
    private long lastSampleMs = UNSET;

    private boolean gravityReady;
    private long baselineSince = UNSET;
    private int baselineSamples;
    private double gravityX, gravityY, gravityZ;
    private double upX, upY, upZ;
    private double filteredX, filteredY, filteredZ;
    private double rawX, rawY, rawZ;
    private long jumpSince = UNSET;
    private double preJumpX, preJumpY, preJumpZ;
    private long excursionSince = UNSET;

    private long axisCandidateSince = UNSET;
    private double axisX, axisY, axisZ;
    private double candidateImpulseX, candidateImpulseY, candidateImpulseZ;
    private boolean departureObserved;
    private long easedSince = UNSET;
    private long brakeSince = UNSET;
    private long brakeUnclearSince = UNSET;
    private long quietSince = UNSET;
    private double speedEvidence, speedAtBrake, brakeImpulse;

    public InertialRideEstimator(RidePlan plan, long startedAtMs) {
        if (plan == null || startedAtMs < 0) {
            throw new IllegalArgumentException("A ride plan and a nonnegative start time are required");
        }
        this.plan = plan;
        epochMs = startedAtMs;
        latestMs = startedAtMs;
        state = new Snapshot(Phase.WAITING, Issue.NONE, plan.origin());
    }

    @Override
    public synchronized Snapshot accept(long elapsedMs, float x, float y, float z) {
        if (elapsedMs < epochMs || elapsedMs <= lastSampleMs) {
            return state; // Buffered pre-action, repeated or out-of-order sensor event.
        }
        latestMs = Math.max(latestMs, elapsedMs);
        if (isFrozen()) {
            return state;
        }
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
            breakContinuity();
            return checkSensorTimeout(); // Invalid readings do not refresh the last valid observation.
        }
        long gap = elapsedMs - lastObservationMs();
        if (gap > SENSOR_GAP_MS) {
            handleDisruption(Issue.SENSOR_INTERRUPTED, elapsedMs);
            if (isFrozen()) {
                return state;
            }
        }
        boolean continuous = lastSampleMs != UNSET && gap <= CONTINUITY_GAP_MS;
        if (!continuous) {
            breakContinuity();
        }
        if (!gravityReady) {
            learnGravity(elapsedMs, x, y, z);
        } else {
            observeMotion(elapsedMs, x, y, z, continuous ? gap : 0);
        }
        lastSampleMs = elapsedMs;
        rawX = x;
        rawY = y;
        rawZ = z;
        return checkSensorTimeout();
    }

    @Override
    public synchronized Snapshot tick(long elapsedMs) {
        latestMs = Math.max(latestMs, elapsedMs);
        return checkSensorTimeout();
    }

    @Override
    public synchronized Snapshot confirmCruising(long elapsedMs) {
        if (!awaitingMotion()) {
            return state;
        }
        if (elapsedMs < 0) {
            throw new IllegalArgumentException("Confirming cruise requires nonnegative elapsed time");
        }
        latestMs = Math.max(latestMs, elapsedMs);
        // Keep a fresh reference, not movement evidence or a gap from before confirmation.
        boolean freshGravity = gravityReady && latestMs - lastObservationMs() <= CONTINUITY_GAP_MS;
        resetAcquisition(latestMs);
        if (freshGravity) {
            setGravity(gravityX, gravityY, gravityZ);
        }
        changePhase(Phase.CRUISING);
        return state;
    }

    @Override
    public synchronized Snapshot calibrate(int stationIndex, long elapsedMs) {
        if (!plan.containsStation(stationIndex) || elapsedMs < 0) {
            throw new IllegalArgumentException("Calibration requires a station on the ride and elapsed time");
        }
        if (state.phase() == Phase.ARRIVED) {
            return state;
        }
        latestMs = Math.max(latestMs, elapsedMs);
        resetAcquisition(latestMs);
        publish(stationIndex == plan.target() ? Phase.ARRIVED : Phase.WAITING, Issue.NONE, stationIndex);
        return state;
    }

    @Override
    public synchronized Snapshot snapshot() {
        return state;
    }

    private void learnGravity(long now, double x, double y, double z) {
        double magnitudeSq = normSquared(x, y, z);
        if (magnitudeSq < GRAVITY_MIN * GRAVITY_MIN || magnitudeSq > GRAVITY_MAX * GRAVITY_MAX) {
            baselineSince = UNSET;
            return;
        }
        if (baselineSince == UNSET || normSquared(x - gravityX, y - gravityY, z - gravityZ)
                > BASELINE_SPREAD * BASELINE_SPREAD) {
            baselineSince = now;
            baselineSamples = 1;
            gravityX = x;
            gravityY = y;
            gravityZ = z;
            return;
        }
        baselineSamples++;
        gravityX += (x - gravityX) / baselineSamples;
        gravityY += (y - gravityY) / baselineSamples;
        gravityZ += (z - gravityZ) / baselineSamples;
        if (now - baselineSince >= BASELINE_MS) {
            setGravity(gravityX, gravityY, gravityZ);
        }
    }

    private void setGravity(double x, double y, double z) {
        gravityX = filteredX = x;
        gravityY = filteredY = y;
        gravityZ = filteredZ = z;
        double length = Math.sqrt(normSquared(x, y, z));
        upX = x / length;
        upY = y / length;
        upZ = z / length;
        gravityReady = true;
    }

    private void observeMotion(long now, double x, double y, double z, long gap) {
        if (jumpSince == UNSET
                && normSquared(x - rawX, y - rawY, z - rawZ) > PHONE_JUMP * PHONE_JUMP) {
            jumpSince = now;
            preJumpX = filteredX;
            preJumpY = filteredY;
            preJumpZ = filteredZ;
        }
        double step = gap == 0 ? 40 : gap;
        double alpha = step / (FILTER_MS + step);
        filteredX += alpha * (x - filteredX);
        filteredY += alpha * (y - filteredY);
        filteredZ += alpha * (z - filteredZ);

        double dx = filteredX - gravityX;
        double dy = filteredY - gravityY;
        double dz = filteredZ - gravityZ;
        double vertical = dx * upX + dy * upY + dz * upZ;
        double hx = dx - upX * vertical;
        double hy = dy - upY * vertical;
        double hz = dz - upZ * vertical;
        double horizontal = Math.sqrt(normSquared(hx, hy, hz));
        if (phoneMoved(now, vertical, horizontal)) {
            handleDisruption(Issue.PHONE_MOVED, now);
            return;
        }

        double seconds = gap / 1_000.0;
        double along = axisX * hx + axisY * hy + axisZ * hz;
        if (awaitingMotion()) {
            if (observeAxisCandidate(now, hx, hy, hz, horizontal, along, seconds, DEPART_ACCEL, DEPART_MS)) {
                speedEvidence = lockAxis(1);
                departureObserved = true;
                changePhase(Phase.STARTING);
            }
        } else if (state.phase() == Phase.CRUISING && !departureObserved) {
            // There is no observed heading. A coherent brake candidate supplies the opposite axis.
            if (observeAxisCandidate(now, hx, hy, hz, horizontal, along, seconds, BRAKE_ACCEL, BRAKE_MS)) {
                brakeImpulse = lockAxis(-1);
                changePhase(Phase.BRAKING);
            }
        } else {
            boolean quiet = horizontal <= QUIET_HORIZONTAL && Math.abs(vertical) <= QUIET_VERTICAL;
            observeSegment(now, along, horizontal, quiet, seconds);
        }
    }

    private boolean phoneMoved(long now, double vertical, double horizontal) {
        // A jolt need not be a pose change. Require a persisting departure from the pre-jolt vector.
        if (jumpSince != UNSET && now - jumpSince >= PHONE_JUMP_HOLD_MS) {
            jumpSince = UNSET;
            if (normSquared(filteredX - preJumpX, filteredY - preJumpY, filteredZ - preJumpZ)
                    > PHONE_DISPLACEMENT * PHONE_DISPLACEMENT) {
                return true;
            }
        }
        if (Math.abs(vertical) > PHONE_VERTICAL || horizontal > PHONE_HORIZONTAL) {
            if (excursionSince == UNSET) {
                excursionSince = now;
            }
            return now - excursionSince >= PHONE_EXCURSION_MS;
        }
        excursionSince = UNSET;
        return false;
    }

    private boolean observeAxisCandidate(long now, double x, double y, double z, double horizontal,
                                         double along, double seconds, double minAccel, long minMs) {
        if (horizontal < minAccel) {
            axisCandidateSince = UNSET;
            return false;
        }
        if (axisCandidateSince == UNSET || along < CANDIDATE_ALIGNMENT * horizontal) {
            axisCandidateSince = now;
            axisX = x / horizontal;
            axisY = y / horizontal;
            axisZ = z / horizontal;
            candidateImpulseX = candidateImpulseY = candidateImpulseZ = 0;
            return false;
        }
        candidateImpulseX += x * seconds;
        candidateImpulseY += y * seconds;
        candidateImpulseZ += z * seconds;
        return now - axisCandidateSince >= minMs;
    }

    /** Turns a coherent candidate into a forward axis and returns its accumulated impulse. */
    private double lockAxis(int sign) {
        double impulse = Math.sqrt(normSquared(candidateImpulseX, candidateImpulseY, candidateImpulseZ));
        axisX = sign * candidateImpulseX / impulse;
        axisY = sign * candidateImpulseY / impulse;
        axisZ = sign * candidateImpulseZ / impulse;
        axisCandidateSince = UNSET;
        return impulse;
    }

    private void observeSegment(long now, double along, double horizontal, boolean quiet, double seconds) {
        // Do not integrate quiet bias over a cruise. This is evidence of speed change, not an odometer.
        double before = speedEvidence;
        if (departureObserved && !quiet && Math.abs(along) >= IMPULSE_ACCEL) {
            speedEvidence = Math.max(0, speedEvidence + along * seconds);
        }
        if (state.phase() == Phase.STARTING) {
            if (along > EASE_ACCEL) {
                easedSince = UNSET;
                return;
            }
            if (easedSince == UNSET) {
                easedSince = now;
            }
            if (now - easedSince < EASE_MS) {
                return;
            }
            changePhase(Phase.CRUISING);
        }

        boolean opposite = along <= -IMPULSE_ACCEL && -along >= BRAKE_ALIGNMENT * horizontal;
        if (state.phase() == Phase.CRUISING) {
            if (!opposite || along > -BRAKE_ACCEL) {
                brakeSince = UNSET;
                return;
            }
            if (brakeSince == UNSET) {
                brakeSince = now;
                speedAtBrake = before;
                brakeImpulse = 0;
            }
            brakeImpulse -= along * seconds;
            if (now - brakeSince >= BRAKE_MS) {
                changePhase(Phase.BRAKING);
            }
            return;
        }

        if (quiet) {
            brakeUnclearSince = UNSET;
            if (quietSince == UNSET) {
                quietSince = now;
            }
            if (now - quietSince >= QUIET_STOP_MS) {
                if (brakeImpulse >= Math.max(MIN_BRAKE_IMPULSE, speedAtBrake * MIN_BRAKE_FRACTION)) {
                    completeStop();
                } else {
                    resumeCruise(); // A brief speed adjustment can be followed by steady motion.
                }
            }
        } else {
            quietSince = UNSET;
            if (opposite) {
                brakeImpulse -= along * seconds;
                brakeUnclearSince = UNSET;
            } else {
                if (brakeUnclearSince == UNSET) {
                    brakeUnclearSince = now;
                }
                if (now - brakeUnclearSince >= LOST_BRAKE_MS) {
                    resumeCruise();
                }
            }
        }
    }

    private void resumeCruise() {
        brakeSince = UNSET;
        brakeUnclearSince = UNSET;
        quietSince = UNSET;
        changePhase(Phase.CRUISING);
    }

    private void completeStop() {
        int next = state.stationIndex() + plan.direction().step();
        setGravity(filteredX, filteredY, filteredZ); // The observed quiet dwell is a fresh reference.
        resetMotionEvidence();
        publish(next == plan.target() ? Phase.ARRIVED : Phase.AT_STATION, Issue.NONE, next);
    }

    private long lastObservationMs() {
        return lastSampleMs == UNSET ? epochMs : lastSampleMs;
    }

    private Snapshot checkSensorTimeout() {
        if (!isFrozen() && latestMs - lastObservationMs() > SENSOR_GAP_MS) {
            handleDisruption(Issue.SENSOR_INTERRUPTED, latestMs);
        }
        return state;
    }

    private void handleDisruption(Issue issue, long now) {
        if (awaitingMotion()) {
            resetAcquisition(now);
        } else {
            publish(Phase.NEEDS_CALIBRATION, issue, state.stationIndex());
        }
    }

    private void resetAcquisition(long now) {
        epochMs = now;
        lastSampleMs = UNSET;
        gravityReady = false;
        resetMotionEvidence();
    }

    private void resetMotionEvidence() {
        departureObserved = false;
        speedEvidence = speedAtBrake = brakeImpulse = 0;
        breakContinuity();
    }

    private void breakContinuity() {
        baselineSince = UNSET;
        axisCandidateSince = UNSET;
        easedSince = UNSET;
        brakeSince = UNSET;
        brakeUnclearSince = UNSET;
        quietSince = UNSET;
        jumpSince = UNSET;
        excursionSince = UNSET;
    }

    private boolean awaitingMotion() {
        return state.phase() == Phase.WAITING || state.phase() == Phase.AT_STATION;
    }

    private boolean isFrozen() {
        return state.phase() == Phase.NEEDS_CALIBRATION || state.phase() == Phase.ARRIVED;
    }

    private void changePhase(Phase phase) {
        publish(phase, Issue.NONE, state.stationIndex());
    }

    private void publish(Phase phase, Issue issue, int station) {
        if (phase != state.phase() || issue != state.issue() || station != state.stationIndex()) {
            state = new Snapshot(phase, issue, station);
        }
    }

    private static double normSquared(double x, double y, double z) {
        return x * x + y * y + z * z;
    }
}
