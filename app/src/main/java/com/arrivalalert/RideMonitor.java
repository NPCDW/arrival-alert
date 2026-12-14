package com.arrivalalert;

import com.arrivalalert.core.RideEstimator.Motion;
import com.arrivalalert.core.RideEstimator.Phase;
import com.arrivalalert.core.RideEstimator.Snapshot;
import com.arrivalalert.core.RidePlan;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.LongFunction;

// The activity and service run in the same process and access this state on the main thread.
final class RideMonitor {
    enum Mode { STARTING, RUNNING, ARRIVED, STOPPED, FAILED }

    static final class State {
        final RidePlan plan;
        final ReminderStrategy strategy;
        final Mode mode;
        final Snapshot sample;
        final String message;
        private final LongFunction<Motion> motionSource;

        State(RidePlan plan, ReminderStrategy strategy, Mode mode, Snapshot sample, String message) {
            this(plan, strategy, mode, sample, message, null);
        }

        State(RidePlan plan, ReminderStrategy strategy, Mode mode, Snapshot sample, String message,
              LongFunction<Motion> motionSource) {
            this.plan = plan;
            this.strategy = strategy;
            this.mode = mode;
            this.sample = sample;
            this.message = message;
            this.motionSource = motionSource;
        }

        Motion motion(long elapsedMs) {
            return motionSource == null ? null : motionSource.apply(elapsedMs);
        }

        boolean isActive() {
            return mode == Mode.STARTING || mode == Mode.RUNNING;
        }

        boolean canConfirmCruising() {
            return mode == Mode.RUNNING && (sample.phase() == Phase.WAITING || sample.phase() == Phase.AT_STATION);
        }
    }

    interface Listener {
        void onRideChanged(State state);
    }

    private static final Set<Listener> listeners = new LinkedHashSet<>();
    private static State state;

    private RideMonitor() {}

    static State current() {
        return state;
    }

    static void addListener(Listener listener) {
        listeners.add(listener);
    }

    static void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    static void publish(State next) {
        state = next;
        for (Listener listener : new ArrayList<>(listeners)) listener.onRideChanged(next);
    }
}
