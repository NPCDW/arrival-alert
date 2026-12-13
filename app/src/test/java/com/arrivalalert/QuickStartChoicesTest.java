package com.arrivalalert;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.arrivalalert.core.RidePlan;
import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RoutePath;
import com.arrivalalert.core.RoutePlanner;

import org.junit.Test;

import java.util.List;

public final class QuickStartChoicesTest {
    private final RouteMap map = RouteCodecTest.map();
    private final RoutePath loop = RouteCodecTest.path();
    private final RoutePath branch = RoutePlanner.find(map, "branch", loop.name(), "b", "d", List.of());

    @Test
    public void onlyUsableMatchShowsItsFullSavedRouteAndIsReadyToConfirm() {
        RoutePath unnamed = RoutePlanner.find(map, "unnamed", "无名终点", "a", "b", List.of());
        RoutePath broken = new RoutePath("broken", "断路", map.id(), List.of("a", "c"), List.of("ab"), List.of());
        List<RidePlan> plans = QuickStartChoices.available(List.of("deleted", unnamed.id(), broken.id(), loop.id()),
                List.of(branch, unnamed, broken, loop), List.of(map));

        assertEquals(1, plans.size());
        assertEquals(0, QuickStartChoices.initialSelection(plans, null));
        RidePlan preview = plans.get(0);
        assertSame(map, preview.map());
        assertSame(loop, preview.route());
        assertEquals(RidePlan.Direction.FORWARD, preview.direction());
        assertEquals(0, preview.origin());
        assertEquals(4, preview.target());
    }

    @Test
    public void multipleMatchesKeepWindowOrderAndRestoreOnlyByRouteId() {
        List<RidePlan> plans = QuickStartChoices.available(List.of(branch.id(), loop.id()),
                List.of(loop, branch), List.of(map));

        assertEquals(2, plans.size());
        assertSame(branch, plans.get(0).route());
        assertEquals("第 1 站", plans.get(0).line().stationLabel(0));
        assertEquals("支线", plans.get(0).line().stationLabel(1));
        assertEquals(-1, QuickStartChoices.initialSelection(plans, null));
        assertEquals(-1, QuickStartChoices.initialSelection(plans, "deleted"));
        assertEquals(1, QuickStartChoices.initialSelection(plans, loop.id()));
        assertEquals(0, QuickStartChoices.initialSelection(plans, branch.id()));
    }

    @Test
    public void missingSourceMapLeavesNothingToConfirm() {
        List<RidePlan> plans = QuickStartChoices.available(List.of(loop.id()), List.of(loop), List.of());
        assertTrue(plans.isEmpty());
        assertEquals(-1, QuickStartChoices.initialSelection(plans, loop.id()));
    }
}
