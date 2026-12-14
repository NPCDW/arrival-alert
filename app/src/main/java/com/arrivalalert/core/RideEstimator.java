package com.arrivalalert.core;

public interface RideEstimator {
    enum Phase {
        WAITING, STARTING, CRUISING, AT_STATION, NEEDS_CALIBRATION, ARRIVED
    }

    enum Issue {
        NONE, SENSOR_INTERRUPTED, PHONE_MOVED
    }

    /** Filtered m/s² and progress toward the current motion threshold, timed by samples only.
     * Directional readings use the observed or candidate heading. Otherwise the value is horizontal magnitude. */
    record Motion(double acceleration, boolean directional, long sustainedMs, long requiredMs) {}

    /** Latest state. Unchanged state may be returned as the same immutable object. */
    final class Snapshot {
        private final Phase phase;
        private final Issue issue;
        private final int stationIndex;

        public Snapshot(Phase phase, Issue issue, int stationIndex) {
            this.phase = phase;
            this.issue = issue;
            this.stationIndex = stationIndex;
        }

        public Phase phase() {
            return phase;
        }

        public Issue issue() {
            return issue;
        }

        /** Index of the last inferred or manually confirmed station. */
        public int stationIndex() {
            return stationIndex;
        }
    }

    /** Accepts raw accelerometer readings in m/s², with gravity, at elapsed realtime. */
    Snapshot accept(long elapsedMs, float x, float y, float z);

    /** Checks for missing sensor data; a timer does not count stops. */
    Snapshot tick(long elapsedMs);

    /**
     * Confirms the train is already moving steadily, without advancing the station.
     * Only applies in WAITING or AT_STATION, where no departure has been observed.
     */
    Snapshot confirmCruising(long elapsedMs);

    /** Confirms a station within the ride, then reacquires motion unless it is the target. */
    Snapshot calibrate(int stationIndex, long elapsedMs);

    Snapshot snapshot();

    /** Read-only display data, or null while a fresh measurement is unavailable. */
    Motion motion(long elapsedMs);
}
