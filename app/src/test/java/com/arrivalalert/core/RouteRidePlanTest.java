package com.arrivalalert.core;

import static com.arrivalalert.core.RidePlan.Direction.FORWARD;
import static com.arrivalalert.core.RidePlan.Direction.REVERSE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public final class RouteRidePlanTest {
    @Test
    public void keepsImmutableSourcesAndTheProjectedLineAfterRenamingTheMap() {
        List<RouteMap.Place> places = new ArrayList<>(map().places());
        List<RouteMap.Link> links = new ArrayList<>(map().links());
        RouteMap map = new RouteMap("map", "图", places, links);
        List<String> placeIds = new ArrayList<>(Arrays.asList("a", "b", "c", "b", "d"));
        List<String> linkIds = new ArrayList<>(Arrays.asList("ab", "bc", "bc", "bd"));
        List<String> viaIds = new ArrayList<>(Collections.singletonList("c"));
        RoutePath route = new RoutePath("route", "折返线路", "map", placeIds, linkIds, viaIds);
        RidePlan plan = new RidePlan(map, route, 0, FORWARD, 4);
        places.clear();
        links.clear();
        placeIds.clear();
        linkIds.clear();
        viaIds.clear();

        assertSame(map, plan.map());
        assertSame(route, plan.route());
        assertEquals("route", plan.line().id());
        assertEquals("折返线路", plan.line().name());
        assertEquals(Arrays.asList("起点", "同名", "同名", "同名", "终点"), plan.line().stations());
        assertSame(plan.line(), plan.line());
        RouteMap renamed = map.withPlaceName("b", "新站名");
        assertEquals("新站名", renamed.place("b").name());
        assertEquals("同名", plan.map().place("b").name());
        assertEquals("同名", plan.line().stationName(1));
        assertEquals("同名", plan.line().stationName(3));
        assertEquals(5, plan.route().placeIds().size());
        assertEquals(Arrays.asList("起点", "新站名", "同名", "新站名", "终点"), route.toLine(renamed).stations());
    }

    @Test
    public void repeatedPlacesStaySeparateRidePositionsInBothDirections() {
        RouteMap map = map();
        RoutePath route = RoutePlanner.find(map, "route", "折返线路", "a", "d", Collections.singletonList("c"));
        RidePlan forward = new RidePlan(map, route, 1, FORWARD, 4);
        RidePlan reverse = new RidePlan(map, route, 4, REVERSE, 1);
        assertEquals(Arrays.asList("a", "b", "c", "b", "d"), route.placeIds());
        assertEquals(1, forward.origin());
        assertEquals(4, forward.target());
        assertSame(FORWARD, forward.direction());
        assertEquals(4, reverse.origin());
        assertEquals(1, reverse.target());
        assertSame(REVERSE, reverse.direction());
        assertEquals(3, forward.stopsBetween());
        assertEquals(3, reverse.stopsBetween());
        assertEquals(3, forward.remainingStops(1));
        assertEquals(1, forward.remainingStops(3));
        assertEquals(2, reverse.remainingStops(3));
        assertEquals(0, reverse.remainingStops(1));
        assertTrue(forward.containsStation(2));
        assertFalse(forward.containsStation(0));
        assertThrows(IllegalArgumentException.class, () -> forward.remainingStops(0));

        RidePlan betweenOccurrences = new RidePlan(map, route, 1, FORWARD, 3);
        assertEquals(2, betweenOccurrences.stopsBetween());
        assertEquals(1, betweenOccurrences.remainingStops(2));
        assertEquals("b", route.placeIds().get(betweenOccurrences.origin()));
        assertEquals("b", route.placeIds().get(betweenOccurrences.target()));
    }

    @Test
    public void projectedRidePreservesLegacyDirectionIndexAndNamedTargetValidation() {
        RouteMap map = map().withPlaceName("b", "");
        RoutePath route = RoutePlanner.find(map, "route", "线路", "a", "d", Collections.singletonList("c"));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(map, route, 0, FORWARD, 1));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(map, route, 4, REVERSE, 3));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(map, route, 4, FORWARD, 0));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(map, route, 0, REVERSE, 4));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(map, route, 2, FORWARD, 2));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(map, route, -1, FORWARD, 4));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(map, route, 0, FORWARD, 5));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(map, route, 0, null, 4));
        assertEquals(1, new RidePlan(map, route, 3, FORWARD, 4).stopsBetween());
        assertEquals(3, new RidePlan(map, route, 3, REVERSE, 0).stopsBetween());
    }

    @Test
    public void rejectsMissingOrInconsistentGraphSources() {
        RouteMap map = map();
        RoutePath route = RoutePlanner.find(map, "route", "线路", "a", "d", Collections.emptyList());
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(null, route, 0, FORWARD, 2));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(map, null, 0, FORWARD, 2));
        RouteMap foreign = new RouteMap("other", "图", map.places(), map.links());
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(foreign, route, 0, FORWARD, 2));
        RouteMap missingLink = new RouteMap("map", "图", map.places(), Collections.singletonList(map.link("ab")));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(missingLink, route, 0, FORWARD, 2));
        RouteMap changedLink = new RouteMap("map", "图", map.places(), Arrays.asList(
                map.link("ab"), new RouteMap.Link("bd", "c", "d")));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(changedLink, route, 0, FORWARD, 2));
    }

    @Test
    public void legacyConstructorKeepsItsOriginalLineAndNeedsNoGraphSources() {
        MetroLine line = new MetroLine("legacy", "旧线路", Arrays.asList("起点", "", "同名", "同名", "终点"));
        RidePlan forward = new RidePlan(line, 1, FORWARD, 4);
        RidePlan reverse = new RidePlan(line, 4, REVERSE, 2);
        assertSame(line, forward.line());
        assertSame(line, reverse.line());
        assertNull(forward.map());
        assertNull(forward.route());
        assertNull(reverse.map());
        assertNull(reverse.route());
        assertEquals(3, forward.stopsBetween());
        assertEquals(2, reverse.stopsBetween());
        assertEquals(1, reverse.remainingStops(3));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(line, 0, FORWARD, 1));
    }

    @Test
    public void existingEstimatorUsesOccurrenceIndicesWithGraphBackedRides() {
        RouteMap map = map();
        RoutePath route = RoutePlanner.find(map, "route", "折返线路", "a", "d", Collections.singletonList("c"));
        InertialRideEstimator forward = new InertialRideEstimator(new RidePlan(map, route, 0, FORWARD, 4), 0);
        assertEquals(0, forward.snapshot().stationIndex());
        assertEquals(1, forward.calibrate(1, 100).stationIndex());
        assertEquals(3, forward.calibrate(3, 200).stationIndex());
        assertEquals(RideEstimator.Phase.WAITING, forward.snapshot().phase());
        assertEquals(RideEstimator.Phase.ARRIVED, forward.calibrate(4, 300).phase());

        InertialRideEstimator reverse = new InertialRideEstimator(new RidePlan(map, route, 4, REVERSE, 1), 0);
        assertEquals(4, reverse.snapshot().stationIndex());
        assertEquals(3, reverse.calibrate(3, 100).stationIndex());
        assertEquals(RideEstimator.Phase.WAITING, reverse.snapshot().phase());
        assertEquals(RideEstimator.Phase.ARRIVED, reverse.calibrate(1, 200).phase());
    }

    private static RouteMap map() {
        return new RouteMap("map", "图", Arrays.asList(
                new RouteMap.Place("a", "起点", 0f, 0f),
                new RouteMap.Place("b", "同名", 1f, 0f),
                new RouteMap.Place("c", "同名", 2f, 0f),
                new RouteMap.Place("d", "终点", 1f, 1f)), Arrays.asList(
                new RouteMap.Link("ab", "a", "b"),
                new RouteMap.Link("bc", "b", "c"),
                new RouteMap.Link("bd", "b", "d")));
    }
}
