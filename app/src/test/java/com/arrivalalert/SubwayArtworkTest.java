package com.arrivalalert;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RoutePath;
import com.arrivalalert.core.RoutePlanner;

import org.json.JSONObject;
import org.junit.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SubwayArtworkTest {
    @Test
    public void realArtworkMatchesBundledGraphIncludingOffsetTransferAnchors() throws Exception {
        SubwayArtwork.Data artwork = SubwayArtwork.parse(asset("artwork.json"));
        RouteMap map = RouteCodec.decodeMap(asset("route-map.json"));
        assertTrue(SubwayArtwork.isAllowed(map.id(), map.artworkId()));
        assertTrue("Source transfer centers must not disable the retained artwork", artwork.matches(map));
        assertEquals(27, artwork.lines.size());
        assertEquals(411, artwork.stations.size());
        assertEquals(499, artwork.links.size());
        assertEquals("beijing-reference-20261212", map.artworkId());
        assertNotNull(artwork.background);
        assertEquals("maps/beijing/reference-map.jpg", artwork.background.asset);
        assertEquals(3200, artwork.background.width);
        assertEquals(2140, artwork.background.height);
        assertArrayEquals(new float[] {0, 0, 3200, 2140}, artwork.bounds, 0f);
        assertEquals(8f, artwork.lineWidth, 0f);
        for (SubwayArtwork.Station station : artwork.stations.values()) {
            assertEquals(station.transfer ? 13f : 8f, station.radius, 0f);
        }
        List<RouteMap.Place> moved = new ArrayList<>(map.places());
        RouteMap.Place original = moved.get(0);
        moved.set(0, new RouteMap.Place(original.id(), original.name(), original.x() + 100, original.y()));
        assertFalse(artwork.matches(new RouteMap(map.id(), map.name(), moved, map.links(), map.artworkId())));
        assertFalse(SubwayArtwork.isAllowed("custom", map.artworkId()));
        assertFalse(SubwayArtwork.isAllowed(map.id(), "../maps/beijing/artwork.json"));
        assertFalse(SubwayArtwork.isAllowed(map.id(), ""));
    }

    @Test
    public void reverseTraversalUsesSavedOccurrenceLinkAndRetainedBentMidpoint() {
        RoutePath route = new RoutePath("route", "折返", "map", Arrays.asList("a", "b", "c", "b"),
                Arrays.asList("ab", "bc", "bc"), Collections.emptyList());
        assertEquals("ab", SubwayArtwork.routeLinkId(route, 1, 0));
        assertEquals("bc", SubwayArtwork.routeLinkId(route, 3, 2));
        assertEquals("bc", SubwayArtwork.routeLinkId(route, 1, 2));
        assertThrows(IllegalArgumentException.class, () -> SubwayArtwork.routeLinkId(route, 0, 2));
        SubwayArtwork.Polyline bent = new SubwayArtwork.Polyline(0xff123456,
                new float[] {0, 0, 30, 0, 30, 100});
        assertEquals(130, bent.length, 0f);
        assertEquals(30, bent.midX, 0f);
        assertEquals(35, bent.midY, 0f);
        assertEquals(0, bent.tangentX, 0f);
        assertEquals(1, bent.tangentY, 0f);
        assertTrue(bent.joins(0, 0, 30, 100, .1f, .1f));
        assertTrue(bent.joins(7, 0, 30, 100, 16, .1f));
        assertFalse(bent.joins(7, 0, 30, 100, .1f, .1f));
    }

    @Test
    public void sourceLabelOffsetsAndPillWidthMatchAllEightDirections() {
        float[] x = {0, 14, 14, 14, 0, -14, -14, -14};
        float[] y = {-22, -22, 1, 20, 20, 20, 1, -22};
        for (int direction = 0; direction < 8; direction++) {
            assertEquals(x[direction], SubwayArtwork.labelOffsetX(direction), 0f);
            assertEquals(y[direction], SubwayArtwork.labelOffsetY(direction), 0f);
        }
        assertEquals(42, SubwayArtwork.pillWidth("一号线"), 0f);
        assertEquals(78, SubwayArtwork.pillWidth("北京大兴国际机场线"), 0f);
    }

    @Test
    public void parserRejectsInvalidStyleAndGeometryBeforeRendering() throws Exception {
        String original = asset("artwork.json");
        JSONObject badColor = new JSONObject(original);
        badColor.getJSONArray("lines").getJSONObject(0).put("color", "#wrong");
        assertThrows(IllegalArgumentException.class, () -> SubwayArtwork.parse(badColor.toString()));
        JSONObject badDirection = new JSONObject(original);
        badDirection.getJSONArray("stations").getJSONObject(0).put("labelDirection", 8);
        assertThrows(IllegalArgumentException.class, () -> SubwayArtwork.parse(badDirection.toString()));
        JSONObject badBounds = new JSONObject(original);
        badBounds.getJSONArray("bounds").put(2, -Double.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> SubwayArtwork.parse(badBounds.toString()));
        JSONObject badAlignment = new JSONObject(original);
        badAlignment.getJSONArray("stations").getJSONObject(0).put("labelAlign", "middle");
        assertThrows(IllegalArgumentException.class, () -> SubwayArtwork.parse(badAlignment.toString()));
        JSONObject badRadius = new JSONObject(original);
        badRadius.getJSONArray("stations").getJSONObject(0).put("radius", 0);
        assertThrows(IllegalArgumentException.class, () -> SubwayArtwork.parse(badRadius.toString()));
        JSONObject badLabelBounds = new JSONObject(original);
        badLabelBounds.getJSONArray("stations").getJSONObject(0)
                .put("labelBounds", new org.json.JSONArray(new float[] {10, 20, 0, 30}));
        assertThrows(IllegalArgumentException.class, () -> SubwayArtwork.parse(badLabelBounds.toString()));
    }

    @Test
    public void routeSelectionKeepsOneContinuousTrackAndEveryRepeatedOccurrenceWithoutNetworkGeometry() {
        RouteMap map = geometryMap();
        RoutePath route = geometryRoute();
        SubwayArtwork.Data artwork = geometryArtwork(map);
        SubwayArtwork.RouteGeometry selected = SubwayArtwork.selectRoute(map, route);

        assertSame(route, selected.route);
        assertEquals(Arrays.asList(map.place("a"), map.place("b"), map.place("c"), map.place("b")), selected.places);
        assertEquals(Arrays.asList(map.place("a"), map.place("b"), map.place("c")), selected.uniquePlaces);
        assertEquals(Arrays.asList(map.link("ab"), map.link("bc"), map.link("bc")), selected.links);
        List<SubwayArtwork.Polyline> paths = selected.paths(artwork);
        assertEquals(3, paths.size()); // One track on ab; bc is traversed twice.
        assertSame(artwork.links.get("ab").get(0), paths.get(0));
        assertSame(artwork.links.get("bc").get(0), paths.get(1));
        assertSame(paths.get(1), paths.get(2));
        for (SubwayArtwork.Polyline path : paths) assertEquals(0xff123456, path.color);
        assertFalse(paths.contains(artwork.links.get("ab").get(1)));
        assertFalse(paths.contains(artwork.links.get("ac").get(0))); // Chord between selected nodes is not a route edge.
        assertFalse(paths.contains(artwork.links.get("cx").get(0)));
        assertEquals("bc", SubwayArtwork.routeLinkId(route, 3, 2));
        assertArrayEquals(new float[] {-6, -103, 206, 6},
                selected.bounds(artwork, Collections.emptyMap()), 0f);
        assertArrayEquals(new float[] {-10000, -10000, 10000, 10000}, artwork.bounds, 0f);
        assertThrows(UnsupportedOperationException.class, () -> selected.places.clear());
        assertThrows(UnsupportedOperationException.class, () -> selected.links.clear());
        assertThrows(UnsupportedOperationException.class, () -> paths.clear());
    }

    @Test
    public void beijingSharedSectionFollowsLine13OrChangpingInBothDirections() throws Exception {
        RouteMap map = RouteCodec.decodeMap(asset("route-map.json"));
        SubwayArtwork.Data artwork = SubwayArtwork.parse(asset("artwork.json"));
        String[][] journeys = {
                {"霍营", "五道口"}, {"五道口", "霍营"},
                {"生命科学园", "朱房北"}, {"朱房北", "生命科学园"},
                {"西二旗", "朱房北"}, {"朱房北", "西二旗"},
                {"西二旗", "上地"}, {"上地", "西二旗"}
        };
        int[] colors = {0xffffd727, 0xffffd727, 0xffdd85b5, 0xffdd85b5,
                0xffdd85b5, 0xffdd85b5, 0xffffd727, 0xffffd727};
        String shared = "amap:beijing:link:110100023118008:110100023118014";
        for (int i = 0; i < journeys.length; i++) {
            String label = journeys[i][0] + " → " + journeys[i][1];
            RoutePath route = RoutePlanner.find(map, "test", label, placeId(map, journeys[i][0]),
                    placeId(map, journeys[i][1]), Collections.emptyList());
            SubwayArtwork.RouteGeometry selected = SubwayArtwork.selectRoute(map, route);
            List<SubwayArtwork.Polyline> paths = selected.paths(artwork);
            assertEquals(label, route.linkIds().size(), paths.size());
            assertTrue(label, route.linkIds().contains(shared));
            for (SubwayArtwork.Polyline path : paths) assertEquals(label, colors[i], path.color);
            assertSame(paths, selected.paths(artwork));
            if (i < 2) {
                float[] bounds = selected.bounds(artwork, Collections.emptyMap());
                assertTrue("Fit must include the whole journey and exclude the full network", bounds[2] - bounds[0] < 400);
                assertTrue(bounds[3] - bounds[1] < 400);
            }
        }
        RoutePath route = RoutePlanner.find(map, "line13", "霍营到五道口", placeId(map, "霍营"),
                placeId(map, "五道口"), Collections.emptyList());
        assertEquals(Arrays.asList("霍营", "回龙观", "龙泽", "西二旗", "清河站", "上地", "五道口"),
                route.toLine(map).stations());
    }

    @Test
    public void huoyingToTerminal3FollowsSmoothTracksInBothDirections() throws Exception {
        RouteMap map = RouteCodec.decodeMap(asset("route-map.json"));
        SubwayArtwork.Data artwork = SubwayArtwork.parse(asset("artwork.json"));
        String origin = placeId(map, "霍营");
        String target = placeId(map, "3号航站楼");
        RoutePath route = RoutePlanner.find(map, "out", "去机场", origin, target, Collections.emptyList());
        RoutePath back = RoutePlanner.find(map, "back", "返程", target, origin, Collections.emptyList());
        assertEquals(Arrays.asList("霍营", "立水桥", "北苑", "望京西", "太阳宫", "三元桥", "3号航站楼"),
                route.toLine(map).stations());
        List<SubwayArtwork.Polyline> paths = SubwayArtwork.selectRoute(map, route).paths(artwork);
        List<SubwayArtwork.Polyline> reverse = SubwayArtwork.selectRoute(map, back).paths(artwork);
        int[] colors = {0xffffd727, 0xffffd727, 0xffffd727, 0xff01aba0, 0xff009dc6, 0xff9e96ae};
        assertEquals(colors.length, paths.size());
        assertEquals(paths.size(), reverse.size());
        for (int i = 0; i < paths.size(); i++) {
            SubwayArtwork.Polyline path = paths.get(i);
            assertSame(path, reverse.get(paths.size() - 1 - i));
            assertEquals(colors[i], path.color);
            // On this journey sharp changes of direction only occur at stations.
            float[] p = path.points;
            for (int k = 2; k < p.length - 2; k += 2) {
                double ax = p[k] - p[k - 2], ay = p[k + 1] - p[k - 1];
                double bx = p[k + 2] - p[k], by = p[k + 3] - p[k + 1];
                double cosine = (ax * bx + ay * by) / (Math.hypot(ax, ay) * Math.hypot(bx, by));
                assertTrue("Abrupt bend at " + p[k] + "," + p[k + 1], cosine > Math.cos(Math.toRadians(10)));
            }
        }
    }

    @Test
    public void repeatedSharedLinkCanUseDifferentTracksAtDifferentOccurrences() {
        RouteMap base = geometryMap();
        List<RouteMap.Link> links = new ArrayList<>(base.links());
        links.add(new RouteMap.Link("bx", "b", "x"));
        links.add(new RouteMap.Link("ax", "a", "x"));
        RouteMap map = new RouteMap(base.id(), base.name(), base.places(), links);
        SubwayArtwork.Data artwork = geometryArtwork(map);
        Map<String, List<SubwayArtwork.Polyline>> paths = new LinkedHashMap<>(artwork.links);
        paths.put("bx", Collections.singletonList(new SubwayArtwork.Polyline(0xff654321,
                new float[] {100, 0, 9000, 9000})));
        paths.put("ax", Collections.singletonList(new SubwayArtwork.Polyline(0xff123456,
                new float[] {0, 0, 9000, 9000})));
        paths.put("ac", Collections.singletonList(new SubwayArtwork.Polyline(0xff654321,
                new float[] {0, 0, 200, 0})));
        artwork = new SubwayArtwork.Data(artwork.bounds, artwork.lines, artwork.stations, paths);
        RoutePath route = new RoutePath("revisit", "折返换线", map.id(), Arrays.asList("c", "b", "a", "x", "b", "a", "c"),
                Arrays.asList("bc", "ab", "ax", "bx", "ab", "ac"), Collections.singletonList("x"));
        SubwayArtwork.RouteGeometry geometry = SubwayArtwork.selectRoute(map, route);
        List<SubwayArtwork.Polyline> selected = geometry.paths(artwork);
        assertEquals(6, selected.size());
        assertSame(paths.get("ab").get(0), selected.get(1));
        assertSame(paths.get("ab").get(1), selected.get(4));
        for (int i = 0; i < selected.size(); i++) {
            assertEquals(i < 3 ? 0xff123456 : 0xff654321, selected.get(i).color);
        }
        assertArrayEquals(new float[] {-6, -103, 106, 6},
                geometry.bounds(artwork, Collections.emptyMap(), 1, 2), 0f);
        assertArrayEquals(new float[] {-6, -6, 106, 123},
                geometry.bounds(artwork, Collections.emptyMap(), 5, 4), 0f);
        assertSame(selected, geometry.paths(artwork));
    }

    @Test
    public void routeBoundsIncludeOnlySelectedMeasuredLabelsAndTransferIcons() {
        RouteMap map = geometryMap();
        SubwayArtwork.Data artwork = geometryArtwork(map);
        SubwayArtwork.Station transfer = new SubwayArtwork.Station("a", "换乘", 0, 0, 6, true, 0xff123456);
        SubwayArtwork.Station terminal = new SubwayArtwork.Station("b", "很长的终点名称", 100, 0, 2, false, 0xff123456);
        Map<String, float[]> details = new LinkedHashMap<>();
        details.put("a", SubwayArtwork.stationBounds(transfer, 80, -10, 3));
        details.put("b", SubwayArtwork.stationBounds(terminal, 160, -10, 3));
        details.put("x", new float[] {-20000, -20000, 20000, 20000});
        RoutePath route = new RoutePath("short", "短线路", map.id(), Arrays.asList("a", "b"),
                Collections.singletonList("ab"), Collections.emptyList());

        assertArrayEquals(new float[] {-95, -13, 13, 13}, details.get("a"), 0f);
        assertArrayEquals(new float[] {94, -10, 275, 6}, details.get("b"), 0f);
        assertArrayEquals(new float[] {-95, -103, 275, 13},
                SubwayArtwork.selectRoute(map, route).bounds(artwork, details), 0f);
    }

    @Test
    public void genericRouteBoundsAndChoicesExcludeOffRoutePlacesWithoutLosingRevisits() {
        RouteMap map = geometryMap();
        SubwayArtwork.RouteGeometry selected = SubwayArtwork.selectRoute(map, geometryRoute());
        assertEquals(4, selected.places.size());
        assertEquals(3, selected.uniquePlaces.size());
        assertSame(selected.places.get(1), selected.places.get(3));
        assertArrayEquals(new float[] {0, 0, 200, 0}, selected.bounds(null, Collections.emptyMap()), 0f);
        assertTrue(selected.paths(null).isEmpty());
        assertFalse(selected.uniquePlaces.contains(map.place("x")));
    }

    @Test
    public void absentForeignOrStaleRouteHasEmptyGeometryAndFiniteResetBounds() {
        RouteMap map = geometryMap();
        RoutePath foreign = new RoutePath("foreign", "外部线路", "another-map", Arrays.asList("a", "b"),
                Collections.singletonList("ab"), Collections.emptyList());
        RoutePath missingPlace = new RoutePath("missing-place", "无效地点", map.id(), Arrays.asList("a", "missing"),
                Collections.singletonList("ab"), Collections.emptyList());
        RoutePath missingLink = new RoutePath("missing-link", "无效连接", map.id(), Arrays.asList("a", "b"),
                Collections.singletonList("missing"), Collections.emptyList());
        RoutePath wrongEndpoints = new RoutePath("wrong-edge", "错误端点", map.id(), Arrays.asList("a", "c"),
                Collections.singletonList("ab"), Collections.emptyList());
        SubwayArtwork.Data artwork = geometryArtwork(map);
        assertFalse(SubwayArtwork.selectRoute(map, geometryRoute()).paths(artwork).isEmpty());
        for (RoutePath route : Arrays.asList(null, foreign, missingPlace, missingLink, wrongEndpoints)) {
            SubwayArtwork.RouteGeometry empty = SubwayArtwork.selectRoute(map, route);
            assertNull(empty.route);
            assertTrue(empty.places.isEmpty());
            assertTrue(empty.uniquePlaces.isEmpty());
            assertTrue(empty.links.isEmpty());
            assertTrue(empty.paths(artwork).isEmpty());
            assertArrayEquals(new float[] {-40, -40, 40, 40}, empty.bounds(artwork, Collections.emptyMap()), 0f);
            assertArrayEquals(new float[] {-40, -40, 40, 40}, empty.bounds(null, Collections.emptyMap()), 0f);
        }
    }

    @Test
    public void changingRouteRecomputesBoundsWithoutPreviousBendsOrStationLabels() {
        RouteMap map = geometryMap();
        SubwayArtwork.Data artwork = geometryArtwork(map);
        Map<String, float[]> details = Collections.singletonMap("a", new float[] {-300, -400, 50, 50});
        assertArrayEquals(new float[] {-300, -400, 206, 50},
                SubwayArtwork.selectRoute(map, geometryRoute()).bounds(artwork, details), 0f);
        RoutePath changed = new RoutePath("changed", "另一条线路", map.id(), Arrays.asList("c", "b"),
                Collections.singletonList("bc"), Collections.emptyList());
        SubwayArtwork.RouteGeometry selected = SubwayArtwork.selectRoute(map, changed);
        assertEquals(Arrays.asList(map.place("c"), map.place("b")), selected.places);
        assertArrayEquals(new float[] {94, -6, 206, 6}, selected.bounds(artwork, details), 0f);
        assertEquals(Collections.singletonList(artwork.links.get("bc").get(0)), selected.paths(artwork));
    }

    @Test
    public void rideBoundsFitOnlyTraversedOccurrencesAndTheirDetailsInEitherDirection() {
        RouteMap map = geometryMap();
        SubwayArtwork.Data artwork = geometryArtwork(map);
        SubwayArtwork.RouteGeometry selected = SubwayArtwork.selectRoute(map, geometryRoute());
        Map<String, float[]> details = new LinkedHashMap<>();
        details.put("a", new float[] {-300, -400, 50, 50});
        details.put("b", new float[] {90, -20, 160, 30});
        details.put("x", new float[] {-20000, -20000, 20000, 20000});

        float[] expected = {90, -20, 206, 30};
        assertArrayEquals(expected, selected.bounds(artwork, details, 1, 3), 0f);
        assertArrayEquals(expected, selected.bounds(artwork, details, 3, 1), 0f);
        assertArrayEquals(new float[] {100, 0, 200, 0},
                selected.bounds(null, Collections.emptyMap(), 3, 1), 0f);
        assertArrayEquals(new float[] {-300, -400, 206, 50}, selected.bounds(artwork, details), 0f);
        assertEquals(4, selected.places.size());
        assertSame(selected.places.get(1), selected.places.get(3));
    }

    @Test
    public void measuredStationBoundsRespectAllSourceLabelAlignments() {
        float[][] expected = {
                {59, 168, 141, 206}, {94, 168, 195, 206}, {94, 191, 195, 206}, {94, 194, 195, 224},
                {59, 194, 141, 224}, {5, 194, 106, 224}, {5, 191, 106, 206}, {5, 168, 106, 206}
        };
        for (int direction = 0; direction < 8; direction++) {
            SubwayArtwork.Station station = new SubwayArtwork.Station("station", "站名", 100, 200,
                    direction, false, 0xff123456);
            assertArrayEquals("Direction " + direction, expected[direction],
                    SubwayArtwork.stationBounds(station, 80, -9, 3), 0f);
        }
    }

    @Test
    public void explicitAnchorsOverrideDirectionAndIncludeBilingualSourceBounds() throws Exception {
        JSONObject json = new JSONObject(asset("artwork.json"));
        JSONObject record = json.getJSONArray("stations").getJSONObject(0);
        String id = record.getString("id");
        record.put("x", 100).put("y", 200).put("labelDirection", 0)
                .put("labelX", 300).put("labelY", 240).put("radius", 8);
        String[] alignments = {"left", "center", "right"};
        float[][] measured = {{299, 230, 381, 244}, {259, 230, 341, 244}, {219, 230, 301, 244}};
        record.remove("labelBounds");
        for (int i = 0; i < alignments.length; i++) {
            record.put("labelAlign", alignments[i]);
            SubwayArtwork.Station station = SubwayArtwork.parse(json.toString()).stations.get(id);
            assertEquals(300, station.labelX, 0f);
            assertEquals(240, station.labelY, 0f);
            assertEquals(alignments[i], station.labelAlign);
            assertArrayEquals(measured[i], SubwayArtwork.labelBounds(station, 80, -9, 3), 0f);
            assertArrayEquals(new float[] {92, 192, measured[i][2], 244},
                    SubwayArtwork.stationBounds(station, 80, -9, 3), 0f);
        }
        record.put("labelBounds", new org.json.JSONArray(new float[] {210, 215, 390, 270}));
        SubwayArtwork.Station station = SubwayArtwork.parse(json.toString()).stations.get(id);
        assertArrayEquals(new float[] {210, 215, 390, 270},
                SubwayArtwork.labelBounds(station, 80, -9, 3), 0f);
        assertArrayEquals(new float[] {92, 192, 390, 270},
                SubwayArtwork.stationBounds(station, 80, -9, 3), 0f);
    }

    @Test
    public void badgeAnchorIsLeftEdgeAndTextIsCenteredWithoutAndroidRects() {
        SubwayArtwork.BadgeGeometry badge = new SubwayArtwork.BadgeGeometry("一号线", 100, 200);
        assertArrayEquals(new float[] {100, 185, 142, 205}, badge.bounds, 0f);
        assertEquals(121, badge.textX, 0f);
        assertEquals(199, badge.baseline, 0f);
        SubwayArtwork.BadgeGeometry longBadge = new SubwayArtwork.BadgeGeometry("北京大兴国际机场线", -20, 30);
        assertArrayEquals(new float[] {-20, 15, 58, 35}, longBadge.bounds, 0f);
        assertEquals(19, longBadge.textX, 0f);
    }

    private static RouteMap geometryMap() {
        return new RouteMap("map", "测试图", Arrays.asList(
                new RouteMap.Place("a", "同名", 0, 0),
                new RouteMap.Place("b", "", 100, 0),
                new RouteMap.Place("c", "同名", 200, 0),
                new RouteMap.Place("x", "不在线路中", 9000, 9000)), Arrays.asList(
                new RouteMap.Link("ab", "a", "b"), new RouteMap.Link("bc", "b", "c"),
                new RouteMap.Link("ac", "a", "c"), new RouteMap.Link("cx", "c", "x")));
    }

    private static RoutePath geometryRoute() {
        return new RoutePath("route", "折返", "map", Arrays.asList("a", "b", "c", "b"),
                Arrays.asList("ab", "bc", "bc"), Collections.singletonList("c"));
    }

    private static SubwayArtwork.Data geometryArtwork(RouteMap map) {
        Map<String, SubwayArtwork.Station> stations = new LinkedHashMap<>();
        for (RouteMap.Place place : map.places()) {
            stations.put(place.id(), new SubwayArtwork.Station(place.id(), place.name(), place.x(), place.y(),
                    2, false, 0xff123456));
        }
        SubwayArtwork.Polyline firstColor = new SubwayArtwork.Polyline(0xff123456,
                new float[] {0, 0, 25, -100, 100, 0});
        SubwayArtwork.Polyline secondColor = new SubwayArtwork.Polyline(0xff654321,
                new float[] {0, 0, 60, 120, 100, 0});
        SubwayArtwork.Polyline unrelated = new SubwayArtwork.Polyline(0xffabcdef,
                new float[] {0, 0, -5000, -5000, 200, 0});
        Map<String, List<SubwayArtwork.Polyline>> links = new LinkedHashMap<>();
        links.put("ab", Arrays.asList(firstColor, secondColor));
        links.put("bc", Collections.singletonList(new SubwayArtwork.Polyline(0xff123456,
                new float[] {100, 0, 200, 0})));
        links.put("ac", Collections.singletonList(unrelated));
        links.put("cx", Collections.singletonList(new SubwayArtwork.Polyline(0xffabcdef,
                new float[] {200, 0, 9000, 9000})));
        return new SubwayArtwork.Data(new float[] {-10000, -10000, 10000, 10000},
                Collections.singletonList(new SubwayArtwork.Line("full-network", "完整线路", unrelated,
                        new float[] {-9000, -9000})), stations, links);
    }

    private static String placeId(RouteMap map, String name) {
        for (RouteMap.Place place : map.places()) if (name.equals(place.name())) return place.id();
        throw new AssertionError("Missing station " + name);
    }

    private static String asset(String file) throws Exception {
        try (InputStream input = SubwayArtworkTest.class.getClassLoader().getResourceAsStream("maps/beijing/" + file)) {
            assertNotNull("Missing bundled source asset " + file, input);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
