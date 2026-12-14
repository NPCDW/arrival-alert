package com.arrivalalert.core;

/**
 * Counts a stop after sustained forward acceleration followed by sustained braking.
 * Confirming cruise skips the departure. An accelerometer cannot distinguish steady motion from
 * standing still, or a station from an identical stop in a tunnel.
 */
public final class InertialRideEstimator implements RideEstimator {
    private static final long UNSET = -1L;
    private static final long BASELINE_MS = 1_200;
    private static final long CONTINUITY_GAP_MS = 250;
    private static final long SENSOR_GAP_MS = 2_500;
    private static final double FILTER_MS = 175;

    private static final long MOTION_MS = 5_000;
    private static final double MIN_HORIZONTAL = 1e-6; // Ignore numerical residue when projecting gravity.
    private static final double CANDIDATE_ALIGNMENT = 0.98;
    private static final double BRAKE_ALIGNMENT = 0.65;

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
    private double horizontalAcceleration = Double.NaN;
    private double alongAcceleration;
    private double rawX, rawY, rawZ;
    private long jumpSince = UNSET;
    private double preJumpX, preJumpY, preJumpZ;
    private long excursionSince = UNSET;

    private long candidateSince = UNSET;
    private double axisX, axisY, axisZ;
    private double candidateDirectionX, candidateDirectionY, candidateDirectionZ;
    private boolean axisReady;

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

    @Override
    public synchronized Motion motion(long elapsedMs) {
        if (!Double.isFinite(horizontalAcceleration)
                || Math.max(elapsedMs, latestMs) - lastSampleMs > CONTINUITY_GAP_MS) {
            return null;
        }
        if (isFrozen()) return null;
        long duration = state.phase() == Phase.STARTING ? MOTION_MS
                : candidateSince == UNSET ? 0 : lastSampleMs - candidateSince;
        double value = axisReady ? alongAcceleration
                : duration > 0 && !awaitingMotion() ? -horizontalAcceleration : horizontalAcceleration;
        return new Motion(value, axisReady || duration > 0, duration, MOTION_MS);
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

        // A low-pass filter decays slowly after a pulse. A zero or reversed input must
        // stop its clock even while the displayed reading is still falling toward zero.
        double inputAlongSignal = (x - gravityX) * hx + (y - gravityY) * hy + (z - gravityZ) * hz;
        boolean active = horizontal > MIN_HORIZONTAL && inputAlongSignal > MIN_HORIZONTAL * horizontal;
        observeDirection(now, hx, hy, hz, horizontal, active);
        horizontalAcceleration = horizontal;
        // The sample that confirmed motion may have just established a new forward axis.
        alongAcceleration = projectAlongAxis(hx, hy, hz);
    }

    private double projectAlongAxis(double x, double y, double z) {
        return axisX * x + axisY * y + axisZ * z;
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

    private void observeDirection(long now, double x, double y, double z, double horizontal, boolean active) {
        boolean departing = awaitingMotion();
        double along = projectAlongAxis(x, y, z);
        if (state.phase() == Phase.STARTING) {
            if (active && along >= CANDIDATE_ALIGNMENT * horizontal) return;
            changePhase(Phase.CRUISING);
        }
        if (!active) {
            clearDirectionCandidate();
            return;
        }
        if (axisReady) {
            // Keep the heading across stops so the rest of a long brake cannot start another leg.
            boolean matches = departing ? along >= CANDIDATE_ALIGNMENT * horizontal
                    : -along >= BRAKE_ALIGNMENT * horizontal;
            if (!matches) {
                clearDirectionCandidate();
                return;
            }
            if (candidateSince == UNSET) candidateSince = now;
        } else {
            // Before the first departure, or after manual cruise, infer heading from unit vectors only.
            trackDirection(now, x / horizontal, y / horizontal, z / horizontal);
        }
        if (now - candidateSince < MOTION_MS) return;
        if (!axisReady) lockAxis(departing ? 1 : -1);
        clearDirectionCandidate();
        if (departing) {
            changePhase(Phase.STARTING);
        } else {
            int next = state.stationIndex() + plan.direction().step();
            publish(next == plan.target() ? Phase.ARRIVED : Phase.AT_STATION, Issue.NONE, next);
        }
    }

    private void trackDirection(long now, double unitX, double unitY, double unitZ) {
        double length = Math.sqrt(normSquared(candidateDirectionX, candidateDirectionY, candidateDirectionZ));
        double alignment = unitX * candidateDirectionX + unitY * candidateDirectionY + unitZ * candidateDirectionZ;
        if (candidateSince == UNSET || alignment < CANDIDATE_ALIGNMENT * length) {
            clearDirectionCandidate();
            candidateSince = now;
        }
        candidateDirectionX += unitX;
        candidateDirectionY += unitY;
        candidateDirectionZ += unitZ;
    }

    private void lockAxis(int sign) {
        double directionLength = Math.sqrt(normSquared(
                candidateDirectionX, candidateDirectionY, candidateDirectionZ));
        axisX = sign * candidateDirectionX / directionLength;
        axisY = sign * candidateDirectionY / directionLength;
        axisZ = sign * candidateDirectionZ / directionLength;
        axisReady = true;
    }

    private void clearDirectionCandidate() {
        candidateSince = UNSET;
        candidateDirectionX = candidateDirectionY = candidateDirectionZ = 0;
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
        axisReady = false;
        axisX = axisY = axisZ = 0;
        breakContinuity();
    }

    private void breakContinuity() {
        horizontalAcceleration = Double.NaN;
        baselineSince = UNSET;
        clearDirectionCandidate();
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
