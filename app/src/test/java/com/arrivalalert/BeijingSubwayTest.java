package com.arrivalalert;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RoutePath;
import com.arrivalalert.core.RoutePlanner;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class BeijingSubwayTest {
    @Test
    public void referenceArtworkCoversEveryActiveSourceIdentity() throws Exception {
        byte[] sourceBytes = bytes("source.json");
        JSONObject source = new JSONObject(new String(sourceBytes, StandardCharsets.UTF_8));
        JSONObject metadata = json("source-metadata.json");
        JSONObject artwork = json("artwork.json");
        JSONObject layout = json("reference-layout.json");
        assertEquals("1100", source.getString("i"));
        assertEquals(27, artwork.getJSONArray("lines").length());
        assertEquals(metadata.getString("sourceSha256"), hex(MessageDigest.getInstance("SHA-256").digest(sourceBytes)));
        assertEquals(metadata.getString("layoutSha256"), hex(MessageDigest.getInstance("SHA-256").digest(bytes("reference-layout.json"))));
        assertEquals(metadata.getString("referenceSha256"), hex(MessageDigest.getInstance("SHA-256").digest(bytes("reference-map.jpg"))));
        assertEquals("maps/beijing/reference-map.jpg", artwork.getJSONObject("background").getString("asset"));
        assertEquals(3200, artwork.getJSONObject("background").getInt("width"));
        assertEquals(2140, artwork.getJSONObject("background").getInt("height"));
        Map<String, JSONObject> artLines = index(artwork.getJSONArray("lines"));
        Map<String, JSONObject> calibratedLines = index(layout.getJSONArray("lines"));
        Set<String> sourceStations = new HashSet<>();
        JSONArray sourceLines = source.getJSONArray("l");
        for (int lineIndex = 0; lineIndex < sourceLines.length(); lineIndex++) {
            JSONObject line = sourceLines.getJSONObject(lineIndex);
            if (!"1".equals(line.getString("su"))) continue;
            JSONObject visual = artLines.get(line.getString("ls"));
            assertNotNull(visual);
            assertEquals(line.getString("ln"), visual.getString("name"));
            assertTrue(visual.getString("color").matches("#[A-Fa-f0-9]{6}"));
            assertEquals(calibratedLines.get(line.getString("ls")).getJSONArray("points").toString(),
                    visual.getJSONArray("points").toString());
            JSONArray lineStations = line.getJSONArray("st");
            for (int stationIndex = 0; stationIndex < lineStations.length(); stationIndex++) {
                JSONObject station = lineStations.getJSONObject(stationIndex);
                if ("1".equals(station.getString("su"))) sourceStations.add(station.getString("si"));
            }
        }
        assertEquals(411, sourceStations.size());
        RouteMap map = map();
        assertEquals(sourceStations.size(), map.places().size());
        Map<String, JSONObject> stationLayout = index(layout.getJSONArray("stations"));
        for (RouteMap.Place place : map.places()) {
            JSONObject station = stationLayout.get(place.id());
            assertNotNull(station);
            assertEquals(station.getDouble("x"), place.x(), .001);
            assertEquals(station.getDouble("y"), place.y(), .001);
            assertTrue(place.x() >= 0 && place.x() <= 3200);
            assertTrue(place.y() >= 0 && place.y() <= 2140);
            assertTrue(Double.isFinite(station.getDouble("labelX")));
            assertTrue(Double.isFinite(station.getDouble("labelY")));
        }
        assertFalse(map.places().stream().anyMatch(p -> p.name().equals("八角游乐园")));
        assertEquals(2, map.places().stream().filter(p -> p.name().equals("大红门")).count());
        assertTrue(new String(bytes("beijing.svg"), StandardCharsets.UTF_8).contains("id=\"drag_handle\""));
        byte[] icon = bytes("transfer-station.png");
        assertEquals(137, icon[0] & 255);
        assertEquals('P', icon[1]);
    }

    @Test
    public void landmarkStationsUseMeasuredReferenceCenters() throws Exception {
        RouteMap map = map();
        assertPosition(map, "苹果园", 479, 1069);
        assertPosition(map, "金安桥", 393.5, 1069);
        assertPosition(map, "国贸", 2134.5, 1136.75);
    }

    @Test
    public void lineThirteenKeepsItsTrackStraightThroughSharedTransferSymbols() throws Exception {
        RouteMap map = map();
        JSONObject artwork = json("artwork.json");
        JSONObject layout = json("reference-layout.json");
        JSONObject shangdi = index(layout.getJSONArray("stations")).get(id(map, "上地"));
        JSONObject drawnShangdi = index(artwork.getJSONArray("stations")).get(id(map, "上地"));
        assertEquals("center", shangdi.getString("labelAlign"));
        assertEquals(shangdi.getDouble("labelX"), drawnShangdi.getDouble("labelX"), 0);
        assertEquals(shangdi.getJSONArray("labelBounds").toString(),
                drawnShangdi.getJSONArray("labelBounds").toString());
        assertTrue(shangdi.getJSONArray("labelBounds").getDouble(2)
                < map.place(id(map, "上地")).x() - 8);

        String[][] links = {
                {"110100023118008:110100023118014", "西二旗清河站"},
                {"110100023118014:110100033066013", "上地清河站"},
                {"110100023118008:110100033066011", "西二旗龙泽"}
        };
        Map<String, JSONObject> paths = index(artwork.getJSONArray("links"));
        for (String[] link : links) {
            JSONArray routePoints = paths.get("amap:beijing:link:" + link[0])
                    .getJSONArray("paths").getJSONObject(0).getJSONArray("points");
            for (int i = 0; i < routePoints.length(); i++) {
                if (link[1].equals("西二旗龙泽") && i > 0) continue;
                assertEquals(link[1] + " must follow the 13 号线 centerline",
                        1285, routePoints.getJSONArray(i).getDouble(0), 0.75);
            }
        }

        JSONObject line = index(artwork.getJSONArray("lines")).get("110100033066");
        JSONArray linePoints = line.getJSONArray("points");
        for (int i = 0; i < linePoints.length(); i++) {
            JSONArray point = linePoints.getJSONArray(i);
            if (Math.abs(point.getDouble(1) - 463.5) < 0.01
                    || Math.abs(point.getDouble(1) - 406) < 0.01) {
                assertEquals(1285, point.getDouble(0), 0.75);
            }
        }
    }

    @Test
    public void topologyIsConnectedAndEveryLinkRetainsItsBentSourceGeometry() throws Exception {
        RouteMap map = map();
        JSONObject artwork = json("artwork.json");
        Map<String, JSONObject> visuals = index(artwork.getJSONArray("links"));
        Map<String, List<String>> neighbors = new HashMap<>();
        for (RouteMap.Place place : map.places()) neighbors.put(place.id(), new ArrayList<>());
        int bent = 0;
        assertEquals(499, map.links().size());
        assertEquals(map.links().size(), visuals.size());
        for (RouteMap.Link link : map.links()) {
            neighbors.get(link.from()).add(link.to());
            neighbors.get(link.to()).add(link.from());
            JSONObject visual = visuals.get(link.id());
            assertNotNull(visual);
            JSONArray paths = visual.getJSONArray("paths");
            assertTrue(paths.length() > 0);
            for (int pathIndex = 0; pathIndex < paths.length(); pathIndex++) {
                JSONObject path = paths.getJSONObject(pathIndex);
                JSONArray points = path.getJSONArray("points");
                assertTrue(points.length() >= 2);
                assertTrue(path.getString("color").matches("#[A-Fa-f0-9]{6}"));
                // Transfer symbols may sit between the corresponding line anchors.
                assertNear(map.place(link.from()), points.getJSONArray(0));
                assertNear(map.place(link.to()), points.getJSONArray(points.length() - 1));
                if (points.length() > 2) bent++;
            }
        }
        assertTrue(bent > 100);
        Set<String> visited = new HashSet<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        queue.add(map.places().get(0).id());
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            if (visited.add(current)) queue.addAll(neighbors.get(current));
        }
        assertEquals(map.places().size(), visited.size());
    }

    @Test
    public void routesCrossSharedInterchangesAndCloseBothRingLines() throws Exception {
        RouteMap map = map();
        RoutePath transfer = route(map, "古城", "四道桥");
        assertEquals(Arrays.asList("古城", "苹果园", "金安桥", "四道桥"), transfer.toLine(map).stations());
        assertEquals(Arrays.asList("西直门", "积水潭"), route(map, "西直门", "积水潭").toLine(map).stations());
        assertEquals(Arrays.asList("火器营", "巴沟"), route(map, "火器营", "巴沟").toLine(map).stations());
        assertEquals(Arrays.asList("北新桥", "东直门", "三元桥", "3号航站楼"),
                route(map, "北新桥", "3号航站楼").toLine(map).stations());
        assertEquals(Arrays.asList("三元桥", "2号航站楼"), route(map, "三元桥", "2号航站楼").toLine(map).stations());
        RoutePath crossCity = RoutePlanner.find(map, "test-via", "跨城途经", id(map, "香山"), id(map, "环球度假区"),
                Collections.singletonList(id(map, "国家图书馆")));
        assertTrue(crossCity.toLine(map).stations().contains("国家图书馆"));
        assertTrue(crossCity.placeIds().size() <= RoutePath.MAX_PLACES);
    }

    @Test
    public void codecSnapshotPreservesBuiltinIdentityAndAllGraphReferences() throws Exception {
        RouteMap map = map();
        RouteMap restored = RouteCodec.decodeMap(RouteCodec.encodeMap(map));
        assertEquals("builtin:amap:beijing", restored.id());
        assertEquals("beijing-reference-20261212", restored.artworkId());
        assertEquals(map.places().size(), restored.places().size());
        assertEquals(map.links().size(), restored.links().size());
        RoutePath route = route(map, "国家图书馆", "环球度假区");
        assertEquals(route.toLine(map).stations(), route.toLine(restored).stations());
    }

    private static RouteMap map() throws Exception { return RouteCodec.decodeMap(text("route-map.json")); }
    private static JSONObject json(String file) throws Exception { return new JSONObject(text(file)); }
    private static String text(String file) throws Exception { return new String(bytes(file), StandardCharsets.UTF_8); }
    private static byte[] bytes(String file) throws Exception {
        try (InputStream input = BeijingSubwayTest.class.getClassLoader().getResourceAsStream("maps/beijing/" + file)) {
            assertNotNull("Missing bundled asset: " + file, input);
            return input.readAllBytes();
        }
    }
    private static Map<String, JSONObject> index(JSONArray records) throws Exception {
        Map<String, JSONObject> result = new HashMap<>();
        for (int i = 0; i < records.length(); i++) {
            JSONObject object = records.getJSONObject(i);
            assertTrue(result.put(object.getString("id"), object) == null);
        }
        return result;
    }
    private static String id(RouteMap map, String name) {
        for (RouteMap.Place place : map.places()) if (place.name().equals(name)) return place.id();
        throw new AssertionError("Missing station: " + name);
    }
    private static RoutePath route(RouteMap map, String from, String to) {
        return RoutePlanner.find(map, "test", "测试线路", id(map, from), id(map, to), Collections.emptyList());
    }
    private static void assertPosition(RouteMap map, String name, double x, double y) {
        RouteMap.Place station = map.place(id(map, name));
        assertEquals(name + " x", x, station.x(), .001);
        assertEquals(name + " y", y, station.y(), .001);
    }

    private static void assertNear(RouteMap.Place place, JSONArray point) throws Exception {
        double distance = Math.hypot(place.x() - point.getDouble(0), place.y() - point.getDouble(1));
        assertTrue("Source line anchor should match station " + place.name() + ": " + distance, distance <= 16);
    }
    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder();
        for (byte value : bytes) result.append(String.format("%02x", value & 255));
        return result.toString();
    }
}
