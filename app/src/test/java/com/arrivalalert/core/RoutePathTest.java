package com.arrivalalert.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public final class RoutePathTest {
    @Test
    public void ownsOrderedIdsAndProjectsEveryOccurrenceWithoutLosingNames() {
        RouteMap map = map();
        List<String> places = new ArrayList<>(Arrays.asList(" a ", "b", "c", "b", "d"));
        List<String> links = new ArrayList<>(Arrays.asList(" ab ", "bc", "bc", "bd"));
        List<String> vias = new ArrayList<>(Arrays.asList(" c ", "b"));
        RoutePath path = new RoutePath(" route\u3000", "\u00a0折返线路 ", " map ", places, links, vias);
        places.clear();
        links.clear();
        vias.clear();

        assertEquals("route", path.id());
        assertEquals("折返线路", path.name());
        assertEquals("map", path.mapId());
        assertEquals(Arrays.asList("a", "b", "c", "b", "d"), path.placeIds());
        assertEquals(Arrays.asList("ab", "bc", "bc", "bd"), path.linkIds());
        assertEquals(Arrays.asList("c", "b"), path.viaIds());
        assertThrows(UnsupportedOperationException.class, () -> path.placeIds().clear());
        assertThrows(UnsupportedOperationException.class, () -> path.linkIds().clear());
        assertThrows(UnsupportedOperationException.class, () -> path.viaIds().clear());

        MetroLine line = path.toLine(map);
        assertEquals(path.id(), line.id());
        assertEquals(path.name(), line.name());
        assertEquals(Arrays.asList("同名", "", "同名", "", "终点"), line.stations());
        assertEquals("第 2 站", line.stationLabel(1));
        assertEquals("第 4 站", line.stationLabel(3));
        RouteMap renamed = map.withPlaceName("b", "换乘");
        assertEquals(Arrays.asList("同名", "换乘", "同名", "换乘", "终点"), path.toLine(renamed).stations());
        assertEquals("", line.stationName(1));
    }

    @Test
    public void repeatedViaIdsConsumeDistinctOccurrencesInOrder() {
        RoutePath valid = path(Arrays.asList("a", "b", "c", "b", "d"),
                Arrays.asList("ab", "bc", "bc", "bd"), Arrays.asList("b", "c", "b"));
        assertEquals(Arrays.asList("b", "c", "b"), valid.viaIds());
        assertEquals(5, valid.toLine(map()).stationCount());
        assertThrows(IllegalArgumentException.class,
                () -> path(Arrays.asList("a", "b", "c", "b", "d"),
                        Arrays.asList("ab", "bc", "bc", "bd"), Arrays.asList("c", "a")));
        assertThrows(IllegalArgumentException.class,
                () -> path(Arrays.asList("a", "b", "d"), Arrays.asList("ab", "bd"), Arrays.asList("b", "b")));
        assertThrows(IllegalArgumentException.class,
                () -> path(Arrays.asList("a", "b", "d"), Arrays.asList("ab", "bd"), Collections.singletonList("c")));
        assertThrows(IllegalArgumentException.class,
                () -> path(Arrays.asList("a", "b"), Collections.singletonList("ab"), Arrays.asList("a", "b", "a")));
    }

    @Test
    public void validatesRequiredMetadataAndEveryStoredId() {
        List<String> places = Arrays.asList("a", "b");
        List<String> links = Collections.singletonList("ab");
        List<String> vias = Collections.emptyList();
        for (String invalid : Arrays.asList(null, "", "\u00a0 \u3000")) {
            assertThrows(IllegalArgumentException.class,
                    () -> new RoutePath(invalid, "线路", "map", places, links, vias));
            assertThrows(IllegalArgumentException.class,
                    () -> new RoutePath("route", invalid, "map", places, links, vias));
            assertThrows(IllegalArgumentException.class,
                    () -> new RoutePath("route", "线路", invalid, places, links, vias));
            assertThrows(IllegalArgumentException.class, () -> path(Arrays.asList("a", invalid), links, vias));
            assertThrows(IllegalArgumentException.class, () -> path(places, Collections.singletonList(invalid), vias));
            assertThrows(IllegalArgumentException.class, () -> path(places, links, Collections.singletonList(invalid)));
        }
        String maxName = "线".repeat(48);
        assertEquals(maxName, new RoutePath("route", " " + maxName + " ", "map", places, links, vias).name());
        assertThrows(IllegalArgumentException.class,
                () -> new RoutePath("route", maxName + "线", "map", places, links, vias));
        assertThrows(IllegalArgumentException.class, () -> path(null, links, vias));
        assertThrows(IllegalArgumentException.class, () -> path(places, null, vias));
        assertThrows(IllegalArgumentException.class, () -> path(places, links, null));
    }

    @Test
    public void validatesCountsButAllowsCyclesAndRepeatedEdges() {
        assertThrows(IllegalArgumentException.class,
                () -> path(Collections.emptyList(), Collections.emptyList(), Collections.emptyList()));
        assertThrows(IllegalArgumentException.class,
                () -> path(Collections.singletonList("a"), Collections.emptyList(), Collections.emptyList()));
        assertThrows(IllegalArgumentException.class,
                () -> path(Arrays.asList("a", "b"), Collections.emptyList(), Collections.emptyList()));
        assertThrows(IllegalArgumentException.class,
                () -> path(Arrays.asList("a", "b"), Arrays.asList("ab", "ab"), Collections.emptyList()));
        assertThrows(IllegalArgumentException.class,
                () -> path(Arrays.asList("a", " a "), Collections.singletonList("ab"), Collections.emptyList()));

        RoutePath loop = path(Arrays.asList("a", "b", "c", "a"),
                Arrays.asList("ab", "bc", "ca"), Collections.emptyList());
        assertEquals(Arrays.asList("同名", "", "同名", "同名"), loop.toLine(map()).stations());

        List<String> repeated = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            repeated.add(i % 2 == 0 ? "a" : "b");
        }
        RoutePath max = path(repeated, Collections.nCopies(79, "ab"), Collections.emptyList());
        assertEquals(80, max.toLine(map()).stationCount());
        repeated.add("a");
        assertThrows(IllegalArgumentException.class,
                () -> path(repeated, Collections.nCopies(80, "ab"), Collections.emptyList()));
    }

    @Test
    public void projectionRejectsForeignMapsMissingReferencesAndWrongLinkEndpoints() {
        RouteMap map = map();
        RoutePath valid = path(Arrays.asList("a", "b"), Collections.singletonList("ab"), Collections.emptyList());
        assertThrows(IllegalArgumentException.class, () -> valid.toLine(null));
        assertThrows(IllegalArgumentException.class,
                () -> valid.toLine(new RouteMap("other", map.name(), map.places(), map.links())));
        RouteMap missingPlace = new RouteMap("map", "图",
                Arrays.asList(map.place("a"), map.place("c")), Collections.singletonList(map.link("ca")));
        assertThrows(IllegalArgumentException.class, () -> valid.toLine(missingPlace));
        assertThrows(IllegalArgumentException.class,
                () -> valid.toLine(new RouteMap("map", "图", map.places(), Collections.emptyList())));
        RouteMap changedEndpoints = new RouteMap("map", "图", map.places(),
                Collections.singletonList(new RouteMap.Link("ab", "a", "c")));
        assertThrows(IllegalArgumentException.class, () -> valid.toLine(changedEndpoints));
        RoutePath wrongEdge = path(Arrays.asList("a", "b", "c"), Arrays.asList("ab", "ca"), Collections.emptyList());
        assertThrows(IllegalArgumentException.class, () -> wrongEdge.toLine(map));

        RoutePath reverse = path(Arrays.asList("d", "b", "a"), Arrays.asList("bd", "ab"), Collections.emptyList());
        assertEquals(Arrays.asList("终点", "", "同名"), reverse.toLine(map).stations());
    }

    private static RoutePath path(List<String> places, List<String> links, List<String> vias) {
        return new RoutePath("route", "线路", "map", places, links, vias);
    }

    private static RouteMap map() {
        return new RouteMap("map", "图", Arrays.asList(
                new RouteMap.Place("a", "同名", 0f, 0f),
                new RouteMap.Place("b", "", 1f, 0f),
                new RouteMap.Place("c", "同名", 2f, 0f),
                new RouteMap.Place("d", "终点", 1f, 1f)), Arrays.asList(
                new RouteMap.Link("ab", "a", "b"),
                new RouteMap.Link("bc", "b", "c"),
                new RouteMap.Link("ca", "c", "a"),
                new RouteMap.Link("bd", "b", "d")));
    }
}
