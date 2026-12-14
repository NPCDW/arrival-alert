package com.arrivalalert;

import static com.arrivalalert.core.RideEstimator.Phase.CRUISING;
import static com.arrivalalert.core.RideEstimator.Phase.STARTING;
import static com.arrivalalert.core.RideEstimator.Phase.WAITING;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import com.arrivalalert.core.InertialRideEstimator;
import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.RideEstimator;
import com.arrivalalert.core.RideEstimator.Motion;
import com.arrivalalert.core.RidePlan;

import java.util.Arrays;
import org.junit.Test;

public final class RideTextTest {
    @Test
    public void liveReadingsUpdateWhileThePublishedPhaseStaysTheSame() {
        MetroLine line = new MetroLine("local", "地铁", Arrays.asList("西门", "东站"));
        RidePlan plan = new RidePlan(line, 0, RidePlan.Direction.FORWARD, 1);
        RideEstimator estimator = new InertialRideEstimator(plan, 0);
        RideMonitor.State waiting = new RideMonitor.State(plan, ReminderStrategy.INERTIAL,
                RideMonitor.Mode.RUNNING, estimator.snapshot(), null, estimator::motion);
        assertEquals("加速度  —", RideText.acceleration(waiting.motion(0)));
        for (long ms = 0; ms <= 1_240; ms += 40) estimator.accept(ms, 0, 0, 9.81f);
        assertEquals("水平加速度  0.00 m/s²", RideText.acceleration(waiting.motion(1_240)));
        for (long ms = 1_280; ms < 6_280; ms += 40) estimator.accept(ms, -1.5f, 0, 9.81f);
        assertSame(waiting.sample, estimator.accept(6_279, -1.5f, 0, 9.81f));
        Motion motion = waiting.motion(6_279);
        assertEquals("行进方向加速度  +1.50 m/s²", RideText.acceleration(motion));
        assertEquals("连续加速  4.9 / 5.0 秒", RideText.motionProgress(WAITING, motion));
        assertEquals("地铁出发", RideText.phase(estimator.accept(6_280, -1.5f, 0, 9.81f).phase()));
        assertEquals("连续加速  5.0 / 5.0 秒", RideText.motionProgress(STARTING, estimator.motion(6_280)));
    }

    @Test
    public void brakingShowsNegativeAccelerationAndCountsAfterFiveSeconds() {
        Motion braking = new Motion(-0.827, true, 4_999, 5_000);
        assertEquals("行进方向加速度  -0.83 m/s²", RideText.acceleration(braking));
        assertEquals("连续减速  4.9 / 5.0 秒", RideText.motionProgress(CRUISING, braking));
        assertEquals("连续加速  0.0 / 5.0 秒", RideText.motionProgress(RideEstimator.Phase.AT_STATION,
                new Motion(-0.827, true, 0, 5_000)));
        assertEquals("地铁已到站", RideText.phase(RideEstimator.Phase.AT_STATION));
    }
}
