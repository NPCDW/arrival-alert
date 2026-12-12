package com.arrivalalert.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public final class RoutePlannerTest {
    @Test
    public void followsBranchesAndUndirectedLinksAndChoosesTheFewestConnections() {
        RouteMap map = graph(Arrays.asList("a", "b", "c", "d", "e", "f"), Arrays.asList(
                new RouteMap.Link("ab", "a", "b"),
                new RouteMap.Link("bc", "b", "c"),
                new RouteMap.Link("cd", "c", "d"),
                new RouteMap.Link("ae", "a", "e"),
                new RouteMap.Link("ed", "e", "d"),
                new RouteMap.Link("bf", "b", "f")));
        RoutePath route = find(map, "a", "d", Collections.emptyList());
        assertEquals("route", route.id());
        assertEquals("线路", route.name());
        assertEquals("map", route.mapId());
        assertEquals(Arrays.asList("a", "e", "d"), route.placeIds());
        assertEquals(Arrays.asList("ae", "ed"), route.linkIds());
        assertEquals(3, route.toLine(map).stationCount());
        RoutePath reverse = find(map, "d", "a", Collections.emptyList());
        assertEquals(Arrays.asList("d", "e", "a"), reverse.placeIds());
        assertEquals(Arrays.asList("ed", "ae"), reverse.linkIds());
        assertEquals(Arrays.asList("f", "b", "c"), find(map, "f", "c", Collections.emptyList()).placeIds());
    }

    @Test
    public void equalLengthPathsUseStoredLinkOrderRatherThanPlaceNamesOrPlaceOrder() {
        List<RouteMap.Link> links = Arrays.asList(
                new RouteMap.Link("ac", "c", "a"),
                new RouteMap.Link("ab", "a", "b"),
                new RouteMap.Link("bd", "b", "d"),
                new RouteMap.Link("cd", "d", "c"));
        RouteMap map = graph(Arrays.asList("a", "b", "c", "d"), links);
        for (int i = 0; i < 3; i++) {
            RoutePath route = find(map, "a", "d", Collections.emptyList());
            assertEquals(Arrays.asList("a", "c", "d"), route.placeIds());
            assertEquals(Arrays.asList("ac", "cd"), route.linkIds());
        }
        RouteMap reorderedPlaces = graph(Arrays.asList("d", "c", "b", "a"), links);
        assertEquals(Arrays.asList("a", "c", "d"), find(reorderedPlaces, "a", "d", Collections.emptyList()).placeIds());
        RouteMap reorderedLinks = graph(Arrays.asList("a", "b", "c", "d"),
                Arrays.asList(links.get(1), links.get(0), links.get(2), links.get(3)));
        assertEquals(Arrays.asList("a", "b", "d"), find(reorderedLinks, "a", "d", Collections.emptyList()).placeIds());
    }

    @Test
    public void orderedViasRetainRevisitsAndRepeatedEdgesAndOnlyDropTheSharedSeam() {
        RouteMap map = graph(Arrays.asList("a", "b", "c", "d"), Arrays.asList(
                new RouteMap.Link("ab", "a", "b"),
                new RouteMap.Link("bc", "b", "c"),
                new RouteMap.Link("bd", "b", "d")));
        List<String> vias = new ArrayList<>(Arrays.asList("c", "a", "c"));
        RoutePath route = find(map, "a", "d", vias);
        vias.clear();
        assertEquals(Arrays.asList("a", "b", "c", "b", "a", "b", "c", "b", "d"), route.placeIds());
        assertEquals(Arrays.asList("ab", "bc", "bc", "ab", "ab", "bc", "bc", "bd"), route.linkIds());
        assertEquals(Arrays.asList("c", "a", "c"), route.viaIds());
        assertEquals(9, route.toLine(map).stationCount());
        assertEquals(Arrays.asList("a", "b", "c", "b", "d"), find(map, "a", "d", Arrays.asList("c", "b")).placeIds());
    }

    @Test
    public void viasMayRevisitTheOriginAndPassTheTargetBeforeTheFinalOccurrence() {
        RouteMap map = graph(Arrays.asList("a", "b", "c", "d"), Arrays.asList(
                new RouteMap.Link("ab", "a", "b"),
                new RouteMap.Link("bc", "b", "c"),
                new RouteMap.Link("cd", "c", "d")));
        RoutePath route = find(map, "a", "c", Arrays.asList("d", "a"));
        assertEquals(Arrays.asList("a", "b", "c", "d", "c", "b", "a", "b", "c"), route.placeIds());
        assertEquals(Arrays.asList("d", "a"), route.viaIds());
        assertEquals(9, route.toLine(map).stationCount());
        assertEquals(Arrays.asList("a", "b", "c"), find(map, "a", "c", Collections.singletonList("b")).placeIds());
    }

    @Test
    public void unreachableSegmentsAndIsolatedCyclesFailWithReadableChineseMessages() {
        RouteMap disconnected = graph(Arrays.asList("a", "b", "c", "d", "e"), Arrays.asList(
                new RouteMap.Link("ab", "a", "b"),
                new RouteMap.Link("bc", "b", "c"),
                new RouteMap.Link("ca", "c", "a"),
                new RouteMap.Link("de", "d", "e")));
        assertUnreachable(() -> find(disconnected, "a", "d", Collections.emptyList()));
        assertUnreachable(() -> find(disconnected, "a", "c", Collections.singletonList("d")));
        RouteMap noLinks = graph(Arrays.asList("a", "b"), Collections.emptyList());
        assertUnreachable(() -> find(noLinks, "a", "b", Collections.emptyList()));
    }

    @Test
    public void validatesControlPointsAndMetadataBeforePlanning() {
        RouteMap map = chain(3);
        assertThrows(IllegalArgumentException.class, () -> find(null, "p0", "p2", Collections.emptyList()));
        assertThrows(IllegalArgumentException.class, () -> find(map, "p0", "p2", null));
        assertThrows(IllegalArgumentException.class, () -> find(map, "p0", "p0", Collections.singletonList("p1")));
        assertThrows(IllegalArgumentException.class, () -> find(map, "p0", "p2", Collections.singletonList("p0")));
        assertThrows(IllegalArgumentException.class, () -> find(map, "p0", "p2", Collections.singletonList("p2")));
        assertThrows(IllegalArgumentException.class, () -> find(map, "p0", "p2", Arrays.asList("p1", "p1")));
        for (String invalid : Arrays.asList(null, "", "\u00a0\u3000", "missing")) {
            assertThrows(IllegalArgumentException.class, () -> find(map, invalid, "p2", Collections.emptyList()));
            assertThrows(IllegalArgumentException.class, () -> find(map, "p0", invalid, Collections.emptyList()));
            assertThrows(IllegalArgumentException.class, () -> find(map, "p0", "p2", Collections.singletonList(invalid)));
        }
        for (String invalid : Arrays.asList(null, "", "\u3000")) {
            assertThrows(IllegalArgumentException.class,
                    () -> RoutePlanner.find(map, invalid, "线路", "p0", "p2", Collections.emptyList()));
            assertThrows(IllegalArgumentException.class,
                    () -> RoutePlanner.find(map, "route", invalid, "p0", "p2", Collections.emptyList()));
        }
        assertThrows(IllegalArgumentException.class,
                () -> RoutePlanner.find(map, "route", "线".repeat(49), "p0", "p2", Collections.emptyList()));
        RoutePath normalized = RoutePlanner.find(map, " route ", " 线路 ", " p0 ", "p2\u3000", Collections.singletonList(" p1 "));
        assertEquals("route", normalized.id());
        assertEquals("线路", normalized.name());
        assertEquals(Arrays.asList("p0", "p1", "p2"), normalized.placeIds());
        assertEquals(Collections.singletonList("p1"), normalized.viaIds());
    }

    @Test
    public void enforcesEightyOccurrenceLimitAcrossDirectAndCombinedSegments() {
        RouteMap eighty = chain(80);
        assertEquals(80, find(eighty, "p0", "p79", Collections.emptyList()).placeIds().size());
        RouteMap eightyOne = chain(81);
        assertTooLong(() -> find(eightyOne, "p0", "p80", Collections.emptyList()));

        RouteMap chain = chain(40);
        assertEquals(80, find(chain, "p0", "p1", Arrays.asList("p39", "p0")).placeIds().size());
        assertTooLong(() -> find(chain, "p0", "p2", Arrays.asList("p39", "p0")));
        assertTooLong(() -> find(chain, "p0", "p2", Collections.nCopies(79, "p1")));
    }

    @Test
    public void renamingKeepsTheSavedPathAfterTheMapGainsAShortcutUnlessExplicitlyReplanned() {
        RouteMap oldMap = chain(3);
        RoutePath saved = find(oldMap, "p0", "p2", Collections.emptyList());
        List<RouteMap.Link> links = new ArrayList<>(oldMap.links());
        links.add(new RouteMap.Link("shortcut", "p0", "p2"));
        RouteMap updated = new RouteMap(oldMap.id(), oldMap.name(), oldMap.places(), links);

        RoutePath renamed = RoutePlanner.resolve(updated, saved, saved.id(), "通勤线路",
                "p0", "p2", Collections.emptyList(), false);
        assertEquals(saved.placeIds(), renamed.placeIds());
        assertEquals(saved.linkIds(), renamed.linkIds());
        assertEquals("通勤线路", renamed.name());
        RoutePath replanned = RoutePlanner.resolve(updated, saved, saved.id(), "通勤线路",
                "p0", "p2", Collections.emptyList(), true);
        assertEquals(Arrays.asList("p0", "p2"), replanned.placeIds());
        assertEquals(Collections.singletonList("shortcut"), replanned.linkIds());
    }

    @Test
    public void changingEndpointsOrViasReplansTheSavedSelection() {
        RouteMap map = graph(Arrays.asList("a", "b", "c"), Arrays.asList(
                new RouteMap.Link("ab", "a", "b"), new RouteMap.Link("bc", "b", "c"),
                new RouteMap.Link("ac", "a", "c")));
        RoutePath saved = find(map, "a", "c", Collections.emptyList());
        RoutePath via = RoutePlanner.resolve(map, saved, saved.id(), saved.name(),
                "a", "c", Collections.singletonList("b"), false);
        assertEquals(Arrays.asList("a", "b", "c"), via.placeIds());
        RoutePath reverse = RoutePlanner.resolve(map, saved, saved.id(), saved.name(),
                "c", "a", Collections.emptyList(), false);
        assertEquals(Arrays.asList("c", "a"), reverse.placeIds());
    }

    private static void assertUnreachable(Runnable action) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, action::run);
        assertTrue(error.getMessage().contains("无法"));
        assertTrue(error.getMessage().contains("到达"));
    }

    private static void assertTooLong(Runnable action) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, action::run);
        assertTrue(error.getMessage().contains("80"));
        assertTrue(error.getMessage().contains("超过"));
    }

    private static RoutePath find(RouteMap map, String origin, String target, List<String> vias) {
        return RoutePlanner.find(map, "route", "线路", origin, target, vias);
    }

    private static RouteMap chain(int count) {
        List<String> ids = new ArrayList<>();
        List<RouteMap.Link> links = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add("p" + i);
            if (i > 0) {
                links.add(new RouteMap.Link("e" + i, "p" + (i - 1), "p" + i));
            }
        }
        return graph(ids, links);
    }

    private static RouteMap graph(List<String> ids, List<RouteMap.Link> links) {
        List<RouteMap.Place> places = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            places.add(new RouteMap.Place(ids.get(i), "同名", i, 0f));
        }
        return new RouteMap("map", "图", places, links);
    }
}
