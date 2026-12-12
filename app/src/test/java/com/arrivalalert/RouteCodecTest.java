package com.arrivalalert;

import static com.arrivalalert.core.RidePlan.Direction.FORWARD;
import static com.arrivalalert.core.RidePlan.Direction.REVERSE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.RidePlan;
import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RoutePath;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class RouteCodecTest {
    static RouteMap map() {
        return new RouteMap("map", "分支图", Arrays.asList(
                new RouteMap.Place("a", "同名", -3.5f, 12.75f),
                new RouteMap.Place("b", "", 0.25f, 0.5f),
                new RouteMap.Place("c", "同名", 1f, 1f),
                new RouteMap.Place("d", "支线", 0.4f, 0.8f)), Arrays.asList(
                new RouteMap.Link("ab", "a", "b"),
                new RouteMap.Link("bc", "c", "b"),
                new RouteMap.Link("bd", "b", "d")));
    }

    static RoutePath path() {
        return new RoutePath("route", "往返线路", "map", Arrays.asList("a", "b", "c", "b", "a"),
                Arrays.asList("ab", "bc", "bc", "ab"), Arrays.asList("b", "c", "b"));
    }

    @Test
    public void mapPathAndCatalogRoundTripKeepIdsCoordinatesAndRepeatedOccurrences() {
        RouteMap map = map();
        RoutePath path = path();
        RouteMap decodedMap = RouteCodec.decodeMap(RouteCodec.encodeMap(map));
        RoutePath decodedPath = RouteCodec.decodePath(RouteCodec.encodePath(path), decodedMap);
        assertEquals(map.id(), decodedMap.id());
        assertEquals(map.name(), decodedMap.name());
        assertEquals(-3.5f, decodedMap.place("a").x(), 0f);
        assertEquals(12.75f, decodedMap.place("a").y(), 0f);
        assertEquals("", decodedMap.place("b").name());
        assertEquals("c", decodedMap.link("bc").from());
        assertEquals("b", decodedMap.link("bc").to());
        assertEquals(path.id(), decodedPath.id());
        assertEquals(path.name(), decodedPath.name());
        assertEquals(path.mapId(), decodedPath.mapId());
        assertEquals(path.placeIds(), decodedPath.placeIds());
        assertEquals(path.linkIds(), decodedPath.linkIds());
        assertEquals(path.viaIds(), decodedPath.viaIds());
        assertEquals(Arrays.asList("同名", "", "同名", "", "同名"), decodedPath.toLine(decodedMap).stations());

        RouteCodec.Catalog catalog = RouteCodec.decodeCatalog(RouteCodec.encodeCatalog(
                Collections.singletonList(map), Collections.singletonList(path)));
        assertEquals("route", catalog.routes().get(0).id());
        assertEquals("map", catalog.maps().get(0).id());
        assertThrows(UnsupportedOperationException.class, () -> catalog.maps().clear());
        assertThrows(UnsupportedOperationException.class, () -> catalog.routes().clear());
        List<RouteMap> mutable = new ArrayList<>(Collections.singletonList(map));
        RouteCodec.Catalog owned = new RouteCodec.Catalog(mutable, Collections.singletonList(path));
        mutable.clear();
        assertEquals(1, owned.maps().size());
    }

    @Test
    public void mapsWithNoLinksAndMaximumSizeRemainValidWithoutRoutes() {
        List<RouteMap.Place> places = new ArrayList<>();
        for (int i = 0; i < 500; i++) places.add(new RouteMap.Place("p" + i, "", i, -i));
        RouteMap isolated = new RouteMap("isolated", "未连接图", places, Collections.emptyList());
        RouteCodec.Catalog decoded = RouteCodec.decodeCatalog(RouteCodec.encodeCatalog(
                Collections.singletonList(isolated), Collections.emptyList()));
        assertEquals(500, decoded.maps().get(0).places().size());
        assertTrue(decoded.maps().get(0).links().isEmpty());
        assertTrue(decoded.routes().isEmpty());
    }

    @Test
    public void catalogRejectsDuplicateIdsAndDanglingOrMismatchedReferences() throws Exception {
        RouteMap map = map();
        RoutePath path = path();
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.encodeCatalog(
                Arrays.asList(map, map), Collections.singletonList(path)));
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.encodeCatalog(
                Collections.singletonList(map), Arrays.asList(path, path)));
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.encodeCatalog(
                Collections.emptyList(), Collections.singletonList(path)));

        RoutePath broken = new RoutePath("broken", "断路", "map", Arrays.asList("a", "c"),
                Collections.singletonList("ab"), Collections.emptyList());
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.encodeCatalog(
                Collections.singletonList(map), Collections.singletonList(broken)));
        assertThrows(IllegalArgumentException.class,
                () -> RouteCodec.decodePath(RouteCodec.encodePath(broken), map));
        JSONObject encoded = new JSONObject(RouteCodec.encodeCatalog(
                Collections.singletonList(map), Collections.singletonList(path)));
        encoded.getJSONArray("routes").getJSONObject(0).put("mapId", "missing");
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodeCatalog(encoded.toString()));
    }

    @Test
    public void legacyMigrationPreservesLineIdsOrderEmptyAndDuplicateNames() throws Exception {
        String legacy = new JSONArray().put(legacyLine("old:一", "一号线", "同名", "", "同名", "终点"))
                .put(legacyLine("old-two", "二号线", "起点", "终点")).toString();
        RouteCodec.Catalog migrated = RouteCodec.migrateLegacy(legacy);
        RouteCodec.Catalog again = RouteCodec.migrateLegacy(legacy);
        assertEquals(2, migrated.maps().size());
        assertEquals(2, migrated.routes().size());
        for (int line = 0; line < migrated.routes().size(); line++) {
            RouteMap map = migrated.maps().get(line);
            RoutePath path = migrated.routes().get(line);
            assertEquals(map.id(), path.mapId());
            assertEquals(path.placeIds(), again.routes().get(line).placeIds());
            assertEquals(path.linkIds(), again.routes().get(line).linkIds());
            assertEquals(path.placeIds().size() - 1, path.linkIds().size());
            for (int i = 0; i < path.linkIds().size(); i++) {
                RouteMap.Link link = map.link(path.linkIds().get(i));
                assertEquals(path.placeIds().get(i), link.from());
                assertEquals(path.placeIds().get(i + 1), link.to());
            }
        }
        RoutePath first = migrated.routes().get(0);
        assertEquals("old:一", first.id());
        assertEquals("一号线", first.name());
        assertEquals(Arrays.asList("同名", "", "同名", "终点"), first.toLine(migrated.maps().get(0)).stations());
        assertEquals("old-two", migrated.routes().get(1).id());
        assertEquals("legacy-map:old:一", migrated.maps().get(0).id());
        assertEquals("legacy-place:old:一:1", first.placeIds().get(1));
        assertEquals("legacy-link:old:一:1", first.linkIds().get(1));
        assertEquals(0f, migrated.maps().get(0).places().get(0).x(), 0f);
        assertEquals(140f, migrated.maps().get(0).places().get(1).x(), 0f);
        assertEquals(0f, migrated.maps().get(0).places().get(1).y(), 0f);
    }

    @Test
    public void legacyMigrationRejectsWholeArrayForAnyInvalidRecordOrDuplicateId() throws Exception {
        JSONObject valid = legacyLine("ok", "线路", "起点", "终点");
        for (Object bad : Arrays.asList(JSONObject.NULL, 7,
                new JSONObject().put("id", "bad").put("name", "坏线路").put("stations", new JSONArray().put("独站")),
                new JSONObject().put("id", "bad").put("name", "坏线路").put("stations", new JSONArray().put("起点").put(7)),
                new JSONObject().put("id", "bad").put("name", "坏线路").put("stations", new JSONArray().put("起点").put(JSONObject.NULL)),
                legacyLine("ok", "重复 ID", "起点", "终点"))) {
            String json = new JSONArray().put(valid).put(bad).toString();
            assertThrows(IllegalArgumentException.class, () -> RouteCodec.migrateLegacy(json));
        }
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.migrateLegacy("{}"));
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.migrateLegacy("["));
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.migrateLegacy("[] trailing"));
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.migrateLegacy(null));
    }

    @Test
    public void forwardAndReversePlanSnapshotsRetainGraphPathIndicesAndFrozenNames() {
        RouteMap map = map();
        RoutePath path = path();
        for (RidePlan original : Arrays.asList(new RidePlan(map, path, 1, FORWARD, 4),
                new RidePlan(map, path, 4, REVERSE, 2))) {
            String snapshot = RouteCodec.encodePlan(original);
            RouteMap edited = map.withPlaceName("a", "已修改");
            RidePlan decoded = RouteCodec.decodePlan(snapshot);
            assertNotSame(original, decoded);
            assertNotSame(original.map(), decoded.map());
            assertEquals(original.origin(), decoded.origin());
            assertEquals(original.target(), decoded.target());
            assertEquals(original.direction(), decoded.direction());
            assertEquals(original.route().placeIds(), decoded.route().placeIds());
            assertEquals(original.route().linkIds(), decoded.route().linkIds());
            assertEquals(original.route().viaIds(), decoded.route().viaIds());
            assertEquals(original.line().stations(), decoded.line().stations());
            assertEquals(4, decoded.map().places().size());
            assertNotNull(decoded.map().link("bd"));
            assertEquals("同名", decoded.map().place("a").name());
            assertEquals("已修改", edited.place("a").name());
        }
    }

    @Test
    public void legacyPlanConstructorAlsoProducesACompleteValidatedSnapshot() {
        MetroLine line = new MetroLine("legacy", "旧线路", Arrays.asList("起点", "", "同名", "同名"));
        RidePlan decoded = RouteCodec.decodePlan(RouteCodec.encodePlan(new RidePlan(line, 3, REVERSE, 0)));
        assertNotNull(decoded.map());
        assertNotNull(decoded.route());
        assertEquals(line.id(), decoded.route().id());
        assertEquals(line.stations(), decoded.line().stations());
        assertEquals(3, decoded.origin());
        assertEquals(0, decoded.target());
        assertEquals(REVERSE, decoded.direction());
        assertEquals(4, decoded.map().places().size());
        assertEquals(3, decoded.map().links().size());
    }

    @Test
    public void planRejectsInvalidReferencesIndicesTargetsTypesAndVersions() throws Exception {
        String valid = RouteCodec.encodePlan(new RidePlan(map(), path(), 0, FORWARD, 4));
        JSONObject json = new JSONObject(valid).put("origin", 4);
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodePlan(json.toString()));
        for (Object invalid : Arrays.asList(-1, 9, 1.5, "0", JSONObject.NULL)) {
            String bad = new JSONObject(valid).put("origin", invalid).toString();
            assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodePlan(bad));
        }
        for (Object invalid : Arrays.asList("FORWARDS", "forward", 1, JSONObject.NULL)) {
            String bad = new JSONObject(valid).put("direction", invalid).toString();
            assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodePlan(bad));
        }
        for (String key : Arrays.asList("map", "path", "origin", "direction", "target", "version")) {
            JSONObject missing = new JSONObject(valid);
            missing.remove(key);
            assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodePlan(missing.toString()));
        }
        JSONObject unnamedTarget = new JSONObject(valid).put("target", 1);
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodePlan(unnamedTarget.toString()));
        JSONObject wrongMap = new JSONObject(valid);
        wrongMap.getJSONObject("path").put("mapId", "different");
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodePlan(wrongMap.toString()));
        JSONObject brokenLink = new JSONObject(valid);
        brokenLink.getJSONObject("path").getJSONArray("linkIds").put(0, "bd");
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodePlan(brokenLink.toString()));
        JSONObject wrongVersion = new JSONObject(valid).put("version", 999);
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodePlan(wrongVersion.toString()));
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodePlan(valid + " []"));
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodePlan(null));
    }

    @Test
    public void mapAndCatalogRejectWrongJsonTypesInsteadOfCoercingThem() throws Exception {
        String valid = RouteCodec.encodeMap(map());
        JSONObject numericName = new JSONObject(valid);
        numericName.getJSONArray("places").getJSONObject(0).put("name", 7);
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodeMap(numericName.toString()));
        JSONObject stringCoordinate = new JSONObject(valid);
        stringCoordinate.getJSONArray("places").getJSONObject(0).put("x", "1.0");
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodeMap(stringCoordinate.toString()));
        JSONObject overflow = new JSONObject(valid);
        overflow.getJSONArray("places").getJSONObject(0).put("x", Double.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodeMap(overflow.toString()));
        JSONObject nullLinks = new JSONObject(valid).put("links", JSONObject.NULL);
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodeMap(nullLinks.toString()));
        assertThrows(IllegalArgumentException.class,
                () -> RouteCodec.decodeCatalog("{\"version\":\"2\",\"maps\":[],\"routes\":[]}"));
        assertThrows(IllegalArgumentException.class,
                () -> RouteCodec.decodeCatalog("{\"version\":2,\"maps\":[],\"routes\":[null]}"));
        assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodeCatalog("{}"));
    }

    @Test
    public void artworkRoundTripsThroughMapCatalogAndImmutableRideSnapshots() throws Exception {
        RouteMap original = map();
        RouteMap artwork = new RouteMap(original.id(), original.name(), original.places(), original.links(),
                "amap-beijing-20261212");
        String encodedMap = RouteCodec.encodeMap(artwork);
        assertEquals(artwork.artworkId(), new JSONObject(encodedMap).getString("artworkId"));
        RouteMap decoded = RouteCodec.decodeMap(encodedMap);
        assertEquals(artwork.artworkId(), decoded.artworkId());
        assertEquals(original.place("a").x(), decoded.place("a").x(), 0f);
        assertEquals(original.link("bc").from(), decoded.link("bc").from());

        String catalog = RouteCodec.encodeCatalog(Collections.singletonList(artwork),
                Collections.singletonList(path()));
        assertEquals(2, new JSONObject(catalog).getInt("version"));
        assertEquals(artwork.artworkId(), RouteCodec.decodeCatalog(catalog).maps().get(0).artworkId());
        RidePlan plan = new RidePlan(artwork, path(), 4, REVERSE, 0);
        String snapshot = RouteCodec.encodePlan(plan);
        RouteMap edited = artwork.withPlaceName("a", "修改后");
        RidePlan restored = RouteCodec.decodePlan(snapshot);
        assertEquals(artwork.artworkId(), restored.map().artworkId());
        assertEquals(artwork.id(), restored.map().id());
        assertEquals("同名", restored.map().place("a").name());
        assertEquals("修改后", edited.place("a").name());
        assertEquals(artwork.artworkId(), edited.artworkId());
        assertEquals(plan.route().placeIds(), restored.route().placeIds());
        assertEquals(REVERSE, restored.direction());
    }

    @Test
    public void olderV2MapsCatalogsAndPlansWithoutArtworkRemainCompatible() throws Exception {
        JSONObject map = new JSONObject(RouteCodec.encodeMap(map()));
        map.remove("artworkId");
        assertEquals("", RouteCodec.decodeMap(map.toString()).artworkId());
        JSONObject catalog = new JSONObject(RouteCodec.encodeCatalog(Collections.singletonList(map()),
                Collections.singletonList(path())));
        catalog.getJSONArray("maps").getJSONObject(0).remove("artworkId");
        assertEquals(2, catalog.getInt("version"));
        assertEquals("", RouteCodec.decodeCatalog(catalog.toString()).maps().get(0).artworkId());
        JSONObject plan = new JSONObject(RouteCodec.encodePlan(new RidePlan(map(), path(), 0, FORWARD, 4)));
        plan.getJSONObject("map").remove("artworkId");
        assertEquals("", RouteCodec.decodePlan(plan.toString()).map().artworkId());
        map.put("artworkId", "");
        assertEquals("", RouteCodec.decodeMap(map.toString()).artworkId());
    }

    @Test
    public void presentArtworkFieldMustBeAStringInMapsCatalogsAndPlans() throws Exception {
        for (Object invalid : Arrays.asList(7, true, JSONObject.NULL, new JSONArray(), new JSONObject())) {
            JSONObject map = new JSONObject(RouteCodec.encodeMap(map())).put("artworkId", invalid);
            assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodeMap(map.toString()));
            JSONObject catalog = new JSONObject(RouteCodec.encodeCatalog(Collections.singletonList(map()),
                    Collections.singletonList(path())));
            catalog.getJSONArray("maps").getJSONObject(0).put("artworkId", invalid);
            assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodeCatalog(catalog.toString()));
            JSONObject plan = new JSONObject(RouteCodec.encodePlan(new RidePlan(map(), path(), 0, FORWARD, 4)));
            plan.getJSONObject("map").put("artworkId", invalid);
            assertThrows(IllegalArgumentException.class, () -> RouteCodec.decodePlan(plan.toString()));
        }
    }

    static JSONObject legacyLine(String id, String name, String... stations) throws Exception {
        return new JSONObject().put("id", id).put("name", name).put("stations", new JSONArray(Arrays.asList(stations)));
    }
}
