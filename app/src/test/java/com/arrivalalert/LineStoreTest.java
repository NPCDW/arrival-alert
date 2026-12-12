package com.arrivalalert;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RoutePath;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class LineStoreTest {
    @Test
    public void emptyStorageIsUsableAndEveryMutationCommitsOneCompleteCatalog() throws Exception {
        FakePreferences preferences = new FakePreferences();
        LineStore store = new LineStore(preferences);
        assertNull(store.problem());
        assertTrue(store.maps().isEmpty());
        assertTrue(store.routes().isEmpty());
        assertEquals(0, preferences.commits);

        store.saveMap(RouteCodecTest.map());
        assertEquals(1, preferences.commits);
        assertEquals(0, preferences.applies);
        JSONObject firstWrite = new JSONObject(preferences.getString(LineStore.CATALOG_KEY, null));
        assertEquals(RouteCodec.VERSION, firstWrite.getInt("version"));
        assertEquals(1, firstWrite.getJSONArray("maps").length());
        assertEquals(0, firstWrite.getJSONArray("routes").length());
        store.saveRoute(RouteCodecTest.path());
        assertEquals(2, preferences.commits);
        RouteCodec.Catalog decoded = RouteCodec.decodeCatalog(preferences.getString(LineStore.CATALOG_KEY, null));
        assertEquals(1, decoded.maps().size());
        assertEquals(1, decoded.routes().size());
        assertEquals("map", store.findMap("map").id());
        assertEquals("route", store.findRoute("route").id());
        assertNull(store.findMap("missing"));
        assertNull(store.findRoute("missing"));
        assertThrows(UnsupportedOperationException.class, () -> store.maps().clear());
        assertThrows(UnsupportedOperationException.class, () -> store.routes().clear());
        assertEquals(0, preferences.applies);
        assertFalse(preferences.contains(LineStore.LEGACY_KEY));
    }

    @Test
    public void firstMigrationCommitsAndReadsBackBeforePublishingAndKeepsLegacyData() throws Exception {
        FakePreferences preferences = new FakePreferences();
        String legacy = legacy();
        preferences.values.put(LineStore.LEGACY_KEY, legacy);
        preferences.onCommit = () -> assertFalse(preferences.contains(LineStore.CATALOG_KEY));
        LineStore store = new LineStore(preferences);
        assertNull(store.problem());
        assertEquals(1, preferences.commits);
        assertTrue(preferences.newCatalogReads > 0);
        assertEquals(legacy, preferences.getString(LineStore.LEGACY_KEY, null));
        assertEquals(2, store.maps().size());
        assertEquals(2, store.routes().size());
        assertEquals(Arrays.asList("起点", "", "同名", "同名"), store.find("old").stations());
        assertEquals(Arrays.asList("old", "other"), Arrays.asList(store.routes().get(0).id(), store.routes().get(1).id()));
        assertEquals("legacy-map:old", store.findRoute("old").mapId());
        preferences.values.put(LineStore.LEGACY_KEY, "damaged old data is no longer the active format");
        LineStore reopened = new LineStore(preferences);
        assertNull(reopened.problem());
        assertEquals(2, reopened.routes().size());
        assertEquals(1, preferences.commits);
    }

    @Test
    public void invalidLegacyRecordStopsWholeMigrationAndAllWritesWithoutLosingOriginal() throws Exception {
        for (String raw : Arrays.asList("[", "{}", "", "[] trailing",
                new JSONArray().put(RouteCodecTest.legacyLine("good", "好线路", "A", "B"))
                        .put(new JSONObject().put("id", "bad").put("name", "坏线路")
                                .put("stations", new JSONArray().put("单站"))).toString())) {
            FakePreferences preferences = new FakePreferences();
            preferences.values.put(LineStore.LEGACY_KEY, raw);
            LineStore store = new LineStore(preferences);
            assertNotNull(store.problem());
            assertTrue(store.problem().contains("原数据已保留"));
            assertTrue(store.routes().isEmpty());
            assertTrue(store.maps().isEmpty());
            assertWritesBlocked(store);
            assertEquals(raw, preferences.getString(LineStore.LEGACY_KEY, null));
            assertFalse(preferences.contains(LineStore.CATALOG_KEY));
            assertEquals(0, preferences.commits);
        }
    }

    @Test
    public void corruptNewCatalogNeverFallsBackToLegacyOrBecomesWritableEmptyData() throws Exception {
        for (Object corrupt : Arrays.asList("{", "", "null", 5,
                "{\"version\":999,\"maps\":[],\"routes\":[]}",
                "{\"version\":2,\"maps\":[],\"routes\":[{\"id\":\"r\",\"name\":\"线路\","
                        + "\"mapId\":\"missing\",\"placeIds\":[\"a\",\"b\"],\"linkIds\":[\"ab\"],\"viaIds\":[]}]}")) {
            FakePreferences preferences = new FakePreferences();
            String legacy = legacy();
            preferences.values.put(LineStore.LEGACY_KEY, legacy);
            preferences.values.put(LineStore.CATALOG_KEY, corrupt);
            LineStore store = new LineStore(preferences);
            assertNotNull(store.problem());
            assertTrue(store.routes().isEmpty());
            assertWritesBlocked(store);
            assertEquals(corrupt, preferences.values.get(LineStore.CATALOG_KEY));
            assertEquals(legacy, preferences.getString(LineStore.LEGACY_KEY, null));
            assertEquals(0, preferences.commits);
        }
    }

    @Test
    public void newlyDetectedCorruptionKeepsLastValidSnapshotButBlocksEverySave() {
        FakePreferences preferences = savedPreferences();
        LineStore store = new LineStore(preferences);
        assertNull(store.problem());
        assertEquals(1, store.maps().size());
        preferences.values.put(LineStore.CATALOG_KEY, "corruption");
        assertNotNull(store.problem());
        assertEquals("route", store.routes().get(0).id());
        assertWritesBlocked(store);
        assertEquals("corruption", preferences.getString(LineStore.CATALOG_KEY, null));
        assertEquals(0, preferences.commits);
    }

    @Test
    public void saveMapProtectsReferencedPlacesLinksAndEndpointsButAllowsNamesAndUnreferencedEdits() {
        FakePreferences preferences = savedPreferences();
        LineStore store = new LineStore(preferences);
        RouteMap original = RouteCodecTest.map();
        String before = preferences.getString(LineStore.CATALOG_KEY, null);
        RouteMap missingUsedPlace = new RouteMap("map", "图", Arrays.asList(original.place("a"), original.place("b"),
                original.place("d")), Arrays.asList(original.link("ab"), original.link("bd")));
        RouteMap missingUsedLink = new RouteMap("map", "图", original.places(),
                Arrays.asList(original.link("ab"), original.link("bd")));
        RouteMap rewiredUsedLink = new RouteMap("map", "图", original.places(), Arrays.asList(
                original.link("ab"), new RouteMap.Link("bc", "a", "c"), original.link("bd")));
        for (RouteMap broken : Arrays.asList(missingUsedPlace, missingUsedLink, rewiredUsedLink)) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> store.saveMap(broken));
            assertTrue(error.getMessage().contains("往返线路"));
            assertEquals(before, preferences.getString(LineStore.CATALOG_KEY, null));
            assertEquals(0, preferences.commits);
            assertNull(store.problem());
        }
        store.saveMap(original.withPlaceName("b", "换乘站"));
        assertEquals("换乘站", store.find("route").stationName(1));
        assertEquals("换乘站", store.find("route").stationName(3));
        assertEquals(RouteCodecTest.path().placeIds(), store.findRoute("route").placeIds());
        RouteMap current = store.findMap("map");
        RouteMap trimmed = new RouteMap("map", "修订图", Arrays.asList(current.place("a"), current.place("b"),
                current.place("c")), Arrays.asList(current.link("ab"), current.link("bc")));
        store.saveMap(trimmed);
        assertEquals(3, store.findMap("map").places().size());
        assertNull(store.findMap("map").place("d"));
        assertEquals(2, preferences.commits);
    }

    @Test
    public void deleteMapReportsReferencingLineAndWorksAfterThatRouteIsRemoved() {
        FakePreferences preferences = savedPreferences();
        LineStore store = new LineStore(preferences);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> store.deleteMap("map"));
        assertTrue(error.getMessage().contains("往返线路"));
        assertTrue(error.getMessage().contains("请先"));
        assertEquals(0, preferences.commits);
        store.deleteRoute("route");
        assertNull(store.findRoute("route"));
        assertNotNull(store.findMap("map"));
        store.deleteMap("map");
        assertTrue(store.maps().isEmpty());
        assertTrue(store.routes().isEmpty());
        assertEquals(2, preferences.commits);
        store.deleteMap("missing");
        store.deleteRoute("missing");
        assertEquals(2, preferences.commits);
        assertTrue(new LineStore(preferences).maps().isEmpty());
    }

    @Test
    public void saveRouteRejectsMissingMapsPlacesLinksAndDiscontinuousEdgesBeforeWriting() {
        FakePreferences preferences = savedPreferences();
        LineStore store = new LineStore(preferences);
        String before = preferences.getString(LineStore.CATALOG_KEY, null);
        for (RoutePath broken : Arrays.asList(
                new RoutePath("new", "新线路", "unknown", Arrays.asList("a", "b"),
                        Collections.singletonList("ab"), Collections.emptyList()),
                new RoutePath("new", "新线路", "map", Arrays.asList("a", "unknown"),
                        Collections.singletonList("ab"), Collections.emptyList()),
                new RoutePath("new", "新线路", "map", Arrays.asList("a", "b"),
                        Collections.singletonList("unknown"), Collections.emptyList()),
                new RoutePath("new", "新线路", "map", Arrays.asList("a", "c"),
                        Collections.singletonList("ab"), Collections.emptyList()))) {
            assertThrows(IllegalArgumentException.class, () -> store.saveRoute(broken));
            assertEquals(before, preferences.getString(LineStore.CATALOG_KEY, null));
            assertEquals(0, preferences.commits);
            assertNull(store.problem());
        }
    }

    @Test
    public void twoStoreInstancesReloadBeforeMutationsToPreserveEachOthersChanges() {
        FakePreferences preferences = new FakePreferences();
        LineStore first = new LineStore(preferences);
        LineStore second = new LineStore(preferences);
        first.saveMap(RouteCodecTest.map());
        second.saveRoute(RouteCodecTest.path());
        first.saveMap(first.findMap("map").withPlaceName("b", "补名"));
        assertEquals(1, second.maps().size());
        assertEquals(1, first.routes().size());
        assertEquals("补名", second.find("route").stationName(1));
        second.deleteRoute("route");
        first.deleteMap("map");
        assertTrue(second.routes().isEmpty());
        assertTrue(second.maps().isEmpty());
    }

    @Test
    public void unsuccessfulCommitThrowsAndNeverPublishesUnconfirmedData() {
        FakePreferences preferences = savedPreferences();
        LineStore store = new LineStore(preferences);
        preferences.commitSucceeds = false;
        preferences.updateMemoryOnFailedCommit = true;
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> store.saveMap(RouteCodecTest.map().withPlaceName("b", "未确认名称")));
        assertTrue(error.getMessage().contains("无法保存"));
        assertNotNull(store.problem());
        assertEquals("", store.findMap("map").place("b").name());
        assertWritesBlocked(store);
        assertEquals(1, preferences.commits);
        assertEquals(0, preferences.applies);
    }

    @Test
    public void migrationCommitOrReadBackFailureIsVisibleAndPublishesNothing() throws Exception {
        for (int failure = 0; failure < 3; failure++) {
            FakePreferences preferences = new FakePreferences();
            String legacy = legacy();
            preferences.values.put(LineStore.LEGACY_KEY, legacy);
            if (failure == 0) {
                preferences.commitSucceeds = false;
                preferences.updateMemoryOnFailedCommit = true;
            } else if (failure == 1) {
                preferences.afterCommit = () -> preferences.values.put(LineStore.CATALOG_KEY, "corrupt read-back");
            } else {
                preferences.afterCommit = () -> preferences.values.put(LineStore.CATALOG_KEY,
                        RouteCodec.encodeCatalog(Collections.emptyList(), Collections.emptyList()));
            }
            LineStore store = new LineStore(preferences);
            assertNotNull(store.problem());
            assertTrue(store.maps().isEmpty());
            assertTrue(store.routes().isEmpty());
            assertEquals(legacy, preferences.getString(LineStore.LEGACY_KEY, null));
            assertWritesBlocked(store);
            assertEquals(1, preferences.commits);
        }
    }

    @Test
    public void storageReadAndWriteExceptionsRemainVisibleAndNeverUseAsyncApply() {
        FakePreferences readFailure = new FakePreferences();
        readFailure.readFailure = new IllegalStateException("读取故障");
        LineStore unreadable = new LineStore(readFailure);
        assertTrue(unreadable.problem().contains("读取故障"));
        assertWritesBlocked(unreadable);
        assertEquals(0, readFailure.commits);

        FakePreferences writeFailure = savedPreferences();
        LineStore store = new LineStore(writeFailure);
        String before = writeFailure.getString(LineStore.CATALOG_KEY, null);
        writeFailure.writeFailure = new IllegalStateException("写入故障");
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> store.saveMap(RouteCodecTest.map().withPlaceName("b", "补名")));
        assertTrue(error.getMessage().contains("写入故障"));
        assertNotNull(store.problem());
        assertEquals(before, writeFailure.getString(LineStore.CATALOG_KEY, null));
        assertEquals(0, writeFailure.applies);
    }

    @Test
    public void legacyCompatibilitySaveAndDeleteUseAtomicNewCatalogAndKeepLegacySource() throws Exception {
        FakePreferences preferences = new FakePreferences();
        String legacy = legacy();
        preferences.values.put(LineStore.LEGACY_KEY, legacy);
        LineStore store = new LineStore(preferences);
        int migratedCommits = preferences.commits;
        MetroLine line = new MetroLine("new", "兼容线路", Arrays.asList("同名", "", "同名"));
        store.save(line);
        assertEquals(migratedCommits + 1, preferences.commits);
        assertEquals(3, store.list().size());
        assertEquals(line.stations(), store.find("new").stations());
        assertEquals("legacy-map:new", store.findRoute("new").mapId());
        store.save(line.withStationName(1, "补名"));
        assertEquals(3, store.routes().size());
        assertEquals("补名", store.find("new").stationName(1));
        store.delete("new");
        assertNull(store.find("new"));
        assertEquals(legacy, preferences.getString(LineStore.LEGACY_KEY, null));
        assertEquals(0, preferences.applies);
    }

    @Test
    public void freshStoreSeedsAndPersistsOneCompleteBuiltinSnapshotOnlyOnce() {
        FakePreferences preferences = new FakePreferences();
        List<RouteMap> seeds = new ArrayList<>(Collections.singletonList(builtin()));
        preferences.onCommit = () -> assertFalse(preferences.contains(LineStore.CATALOG_KEY));
        LineStore store = new LineStore(preferences, seeds);
        seeds.clear();
        assertNull(store.problem());
        assertEquals(1, preferences.commits);
        assertTrue(preferences.newCatalogReads > 0);
        assertEquals(0, preferences.applies);
        assertEquals(1, store.maps().size());
        assertTrue(store.routes().isEmpty());
        RouteCodec.Catalog persisted = RouteCodec.decodeCatalog(preferences.getString(LineStore.CATALOG_KEY, null));
        assertEquals(RouteCodec.encodeMap(builtin()), RouteCodec.encodeMap(persisted.maps().get(0)));
        assertEquals(BuiltInMaps.BEIJING_ARTWORK_ID, persisted.maps().get(0).artworkId());
        assertEquals(-3.5f, persisted.maps().get(0).place("a").x(), 0f);
        assertNotNull(persisted.maps().get(0).link("bd"));

        // Reloading without defaults proves the graph itself was stored, not just a marker.
        LineStore withoutDefaults = new LineStore(preferences);
        assertEquals(RouteCodec.encodeMap(builtin()), RouteCodec.encodeMap(withoutDefaults.maps().get(0)));
        LineStore reopened = new LineStore(preferences, Collections.singletonList(builtin()));
        assertEquals(1, reopened.maps().size());
        assertNotNull(store.findMap(BuiltInMaps.BEIJING_MAP_ID));
        assertEquals(1, preferences.commits);
    }

    @Test
    public void existingCatalogGainsBuiltinWithoutChangingUserGraphsRoutesOrConcurrentWrites() {
        FakePreferences preferences = savedPreferences();
        LineStore existing = new LineStore(preferences);
        String originalMap = RouteCodec.encodeMap(existing.findMap("map"));
        String originalRoute = RouteCodec.encodePath(existing.findRoute("route"));
        LineStore seeded = new LineStore(preferences, Collections.singletonList(builtin()));
        assertNull(seeded.problem());
        assertEquals(1, preferences.commits);
        assertEquals(2, seeded.maps().size());
        assertEquals("map", seeded.maps().get(0).id());
        assertEquals(BuiltInMaps.BEIJING_MAP_ID, seeded.maps().get(1).id());
        assertEquals(originalMap, RouteCodec.encodeMap(seeded.findMap("map")));
        assertEquals(originalRoute, RouteCodec.encodePath(seeded.findRoute("route")));
        existing.saveMap(existing.findMap("map").withPlaceName("b", "用户补名"));
        assertEquals("用户补名", seeded.find("route").stationName(1));
        assertEquals(2, seeded.maps().size());
        assertEquals(2, new LineStore(preferences, Collections.singletonList(builtin())).maps().size());
        assertEquals(2, preferences.commits);
    }

    @Test
    public void validEmptyV2CatalogGetsBuiltinWithoutCreatingAnyRoute() {
        FakePreferences preferences = new FakePreferences();
        preferences.values.put(LineStore.CATALOG_KEY,
                RouteCodec.encodeCatalog(Collections.emptyList(), Collections.emptyList()));
        LineStore store = new LineStore(preferences, Collections.singletonList(builtin()));
        assertNull(store.problem());
        assertEquals(1, store.maps().size());
        assertTrue(store.routes().isEmpty());
        assertEquals(1, preferences.commits);
        assertEquals(1, new LineStore(preferences, Collections.singletonList(builtin())).maps().size());
        assertEquals(1, preferences.commits);
    }

    @Test
    public void migrationAndBuiltinSeedingShareOneVerifiedCommitAndRetainLegacySource() throws Exception {
        FakePreferences preferences = new FakePreferences();
        String legacy = legacy();
        preferences.values.put(LineStore.LEGACY_KEY, legacy);
        preferences.onCommit = () -> {
            assertFalse(preferences.contains(LineStore.CATALOG_KEY));
            assertEquals(legacy, preferences.getString(LineStore.LEGACY_KEY, null));
        };
        LineStore store = new LineStore(preferences, Collections.singletonList(builtin()));
        assertNull(store.problem());
        assertEquals(1, preferences.commits);
        assertEquals(3, store.maps().size());
        assertEquals(2, store.routes().size());
        assertEquals(Arrays.asList("起点", "", "同名", "同名"), store.find("old").stations());
        assertEquals("legacy-map:old", store.findRoute("old").mapId());
        assertEquals(BuiltInMaps.BEIJING_MAP_ID, store.maps().get(2).id());
        assertEquals(legacy, preferences.getString(LineStore.LEGACY_KEY, null));
        assertTrue(preferences.newCatalogReads > 0);
        RouteCodec.Catalog persisted = RouteCodec.decodeCatalog(preferences.getString(LineStore.CATALOG_KEY, null));
        assertEquals(3, persisted.maps().size());
        assertEquals(2, persisted.routes().size());
        assertEquals(BuiltInMaps.BEIJING_ARTWORK_ID, persisted.maps().get(2).artworkId());
        assertEquals(3, new LineStore(preferences, Collections.singletonList(builtin())).maps().size());
        assertEquals(1, preferences.commits);
    }

    @Test
    public void reservedBuiltinIdAlwaysUsesTheBundledMap() {
        FakePreferences preferences = new FakePreferences();
        RouteMap source = builtin();
        RouteMap stale = new RouteMap(source.id(), "旧内置图", source.places(), source.links(), "amap-beijing-20261212");
        RoutePath route = new RoutePath("saved", "已保存线路", source.id(),
                Arrays.asList("a", "b"), Collections.singletonList("ab"), Collections.emptyList());
        preferences.values.put(LineStore.CATALOG_KEY,
                RouteCodec.encodeCatalog(Collections.singletonList(stale), Collections.singletonList(route)));
        LineStore store = new LineStore(preferences, Collections.singletonList(source));
        assertNull(store.problem());
        assertEquals(RouteCodec.encodeMap(source), RouteCodec.encodeMap(store.maps().get(0)));
        assertEquals(route.id(), store.routes().get(0).id());
        assertTrue(BuiltInMaps.isBuiltIn(store.maps().get(0)));
        assertEquals(1, preferences.commits);
        assertEquals(source.artworkId(), new LineStore(preferences, Collections.singletonList(source))
                .maps().get(0).artworkId());
        assertEquals(1, preferences.commits);
    }

    @Test
    public void bundledCoordinateCorrectionsReplaceTheCachedMapOnce() {
        FakePreferences preferences = new FakePreferences();
        RouteMap persisted = builtin();
        preferences.values.put(LineStore.CATALOG_KEY,
                RouteCodec.encodeCatalog(Collections.singletonList(persisted), Collections.emptyList()));
        List<RouteMap.Place> places = new ArrayList<>(persisted.places());
        RouteMap.Place old = places.get(0);
        places.set(0, new RouteMap.Place(old.id(), old.name(), old.x() + 100, old.y() + 20));
        RouteMap corrected = new RouteMap(persisted.id(), persisted.name(), places,
                persisted.links(), persisted.artworkId());
        LineStore store = new LineStore(preferences, Collections.singletonList(corrected));
        assertNull(store.problem());
        assertEquals(old.x() + 100, store.maps().get(0).place(old.id()).x(), 0f);
        assertEquals(old.y() + 20, store.maps().get(0).place(old.id()).y(), 0f);
        assertEquals(1, preferences.commits);
        store.maps();
        assertEquals(1, preferences.commits);
    }

    @Test
    public void readonlyBuiltinRejectsDeleteEditAndArtworkStrippingButAllowsExtractedRoutes() {
        FakePreferences preferences = new FakePreferences();
        LineStore store = new LineStore(preferences, Collections.singletonList(builtin()));
        RouteMap map = store.findMap(BuiltInMaps.BEIJING_MAP_ID);
        String original = preferences.getString(LineStore.CATALOG_KEY, null);
        for (RouteMap edited : Arrays.asList(map, map.withPlaceName("b", "不应修改"),
                new RouteMap(map.id(), "伪装的自定义图", map.places(), map.links()),
                new RouteMap(map.id(), "更换底图标识", map.places(), map.links(), "custom"))) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> store.saveMap(edited));
            assertTrue(error.getMessage().contains("只读"));
            assertEquals(original, preferences.getString(LineStore.CATALOG_KEY, null));
        }
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> store.deleteMap(BuiltInMaps.BEIJING_MAP_ID));
        assertTrue(error.getMessage().contains("只读"));
        assertNull(store.problem());
        assertEquals(1, preferences.commits);
        LineStore withoutDefaults = new LineStore(preferences);
        assertThrows(IllegalArgumentException.class, () -> withoutDefaults.saveMap(
                new RouteMap(map.id(), "去掉标识", map.places(), map.links())));
        assertThrows(IllegalArgumentException.class, () -> withoutDefaults.deleteMap(map.id()));

        RoutePath extracted = new RoutePath("commute", "通勤线路", map.id(), Arrays.asList("a", "b"),
                Collections.singletonList("ab"), Collections.emptyList());
        store.saveRoute(extracted);
        assertEquals(map.id(), store.findRoute("commute").mapId());
        assertEquals(Arrays.asList("同名", "复兴门"), store.find("commute").stations());
        store.saveRoute(new RoutePath(extracted.id(), "新的通勤名称", extracted.mapId(), extracted.placeIds(),
                extracted.linkIds(), extracted.viaIds()));
        store.deleteRoute(extracted.id());
        assertTrue(store.routes().isEmpty());
        assertEquals(RouteCodec.encodeMap(map), RouteCodec.encodeMap(store.findMap(map.id())));
        assertEquals(4, preferences.commits);
    }

    @Test
    public void builtinSeedingNeverConcealsCorruptCatalogOrInvalidLegacyRecords() throws Exception {
        String invalidLegacy = new JSONArray().put(RouteCodecTest.legacyLine("ok", "有效线路", "A", "B"))
                .put(RouteCodecTest.legacyLine("bad", "无效线路", "单站")).toString();
        for (String key : Arrays.asList(LineStore.CATALOG_KEY, LineStore.LEGACY_KEY)) {
            for (Object corrupt : Arrays.asList("[", "", "null", 7, invalidLegacy)) {
                FakePreferences preferences = new FakePreferences();
                preferences.values.put(LineStore.LEGACY_KEY, legacy());
                preferences.values.put(key, corrupt);
                LineStore store = new LineStore(preferences, Collections.singletonList(builtin()));
                assertNotNull(store.problem());
                assertTrue(store.maps().isEmpty());
                assertTrue(store.routes().isEmpty());
                assertWritesBlocked(store);
                assertEquals(corrupt, preferences.values.get(key));
                if (LineStore.LEGACY_KEY.equals(key)) assertFalse(preferences.contains(LineStore.CATALOG_KEY));
                assertEquals(0, preferences.commits);
            }
        }
    }

    @Test
    public void corruptionAfterSeedingKeepsLastVerifiedUserAndBuiltinSnapshotAndBlocksWrites() {
        FakePreferences preferences = savedPreferences();
        LineStore store = new LineStore(preferences, Collections.singletonList(builtin()));
        assertEquals(2, store.maps().size());
        preferences.values.put(LineStore.CATALOG_KEY, "damaged catalog");
        assertNotNull(store.problem());
        assertEquals(2, store.maps().size());
        assertEquals("route", store.routes().get(0).id());
        assertEquals(BuiltInMaps.BEIJING_ARTWORK_ID, store.findMap(BuiltInMaps.BEIJING_MAP_ID).artworkId());
        assertWritesBlocked(store);
        assertThrows(IllegalStateException.class, () -> store.deleteMap(BuiltInMaps.BEIJING_MAP_ID));
        assertEquals("damaged catalog", preferences.getString(LineStore.CATALOG_KEY, null));
        assertEquals(1, preferences.commits);
    }

    @Test
    public void seedCommitOrReadBackFailureNeverPublishesDefaultsOrMigratedData() throws Exception {
        for (int initial = 0; initial < 3; initial++) {
            for (int failure = 0; failure < 3; failure++) {
                FakePreferences preferences = initial == 1 ? savedPreferences() : new FakePreferences();
                String legacy = legacy();
                if (initial == 2) preferences.values.put(LineStore.LEGACY_KEY, legacy);
                if (failure == 0) {
                    preferences.commitSucceeds = false;
                    preferences.updateMemoryOnFailedCommit = true;
                } else if (failure == 1) {
                    preferences.afterCommit = () -> preferences.values.put(LineStore.CATALOG_KEY, "corrupt read-back");
                } else {
                    preferences.afterCommit = () -> preferences.values.put(LineStore.CATALOG_KEY,
                            RouteCodec.encodeCatalog(Collections.emptyList(), Collections.emptyList()));
                }
                LineStore store = new LineStore(preferences, Collections.singletonList(builtin()));
                assertNotNull(store.problem());
                assertTrue(store.maps().isEmpty());
                assertTrue(store.routes().isEmpty());
                assertWritesBlocked(store);
                if (initial == 2) assertEquals(legacy, preferences.getString(LineStore.LEGACY_KEY, null));
                assertEquals(1, preferences.commits);
                assertEquals(0, preferences.applies);
            }
        }
    }

    private static RouteMap builtin() {
        RouteMap source = RouteCodecTest.map().withPlaceName("b", "复兴门");
        return new RouteMap(BuiltInMaps.BEIJING_MAP_ID, "北京地铁", source.places(), source.links(),
                BuiltInMaps.BEIJING_ARTWORK_ID);
    }

    private static void assertWritesBlocked(LineStore store) {
        assertThrows(IllegalStateException.class, () -> store.saveMap(RouteCodecTest.map()));
        assertThrows(IllegalStateException.class, () -> store.saveRoute(RouteCodecTest.path()));
        assertThrows(IllegalStateException.class, () -> store.deleteMap("missing"));
        assertThrows(IllegalStateException.class, () -> store.deleteRoute("missing"));
        assertThrows(IllegalStateException.class, () -> store.save(new MetroLine("test", "线路", Arrays.asList("A", "B"))));
        assertThrows(IllegalStateException.class, () -> store.delete("missing"));
    }

    private static String legacy() throws Exception {
        return new JSONArray().put(RouteCodecTest.legacyLine("old", "原线路", "起点", "", "同名", "同名"))
                .put(RouteCodecTest.legacyLine("other", "另一线路", "A", "B")).toString();
    }

    private static FakePreferences savedPreferences() {
        FakePreferences preferences = new FakePreferences();
        preferences.values.put(LineStore.CATALOG_KEY, RouteCodec.encodeCatalog(
                Collections.singletonList(RouteCodecTest.map()), Collections.singletonList(RouteCodecTest.path())));
        return preferences;
    }

    /** Models the real distinction between failed disk commits and updated in-memory values. */
    private static final class FakePreferences implements SharedPreferences {
        final Map<String, Object> values = new HashMap<>();
        int commits;
        int applies;
        int newCatalogReads;
        boolean commitSucceeds = true;
        boolean updateMemoryOnFailedCommit;
        RuntimeException readFailure;
        RuntimeException writeFailure;
        Runnable onCommit;
        Runnable afterCommit;

        @Override
        public Map<String, ?> getAll() {
            checkRead();
            return new HashMap<>(values);
        }

        @Override
        public String getString(String key, String defaultValue) {
            checkRead();
            if (LineStore.CATALOG_KEY.equals(key)) newCatalogReads++;
            Object value = values.get(key);
            if (value == null) return defaultValue;
            return (String) value;
        }

        @Override
        @SuppressWarnings("unchecked")
        public Set<String> getStringSet(String key, Set<String> defaultValue) {
            checkRead();
            Object value = values.get(key);
            return value == null ? defaultValue : new HashSet<>((Set<String>) value);
        }

        @Override
        public int getInt(String key, int defaultValue) {
            checkRead();
            return values.containsKey(key) ? (Integer) values.get(key) : defaultValue;
        }

        @Override
        public long getLong(String key, long defaultValue) {
            checkRead();
            return values.containsKey(key) ? (Long) values.get(key) : defaultValue;
        }

        @Override
        public float getFloat(String key, float defaultValue) {
            checkRead();
            return values.containsKey(key) ? (Float) values.get(key) : defaultValue;
        }

        @Override
        public boolean getBoolean(String key, boolean defaultValue) {
            checkRead();
            return values.containsKey(key) ? (Boolean) values.get(key) : defaultValue;
        }

        @Override
        public boolean contains(String key) {
            checkRead();
            return values.containsKey(key);
        }

        @Override
        public Editor edit() {
            if (writeFailure != null) throw writeFailure;
            return new FakeEditor();
        }

        @Override
        public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {}

        @Override
        public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {}

        private void checkRead() {
            if (readFailure != null) throw readFailure;
        }

        private final class FakeEditor implements Editor {
            private final Map<String, Object> pending = new HashMap<>();
            private final List<String> removed = new ArrayList<>();
            private boolean clear;

            @Override
            public Editor putString(String key, String value) {
                pending.put(key, value);
                return this;
            }

            @Override
            public Editor putStringSet(String key, Set<String> value) {
                pending.put(key, value == null ? null : new HashSet<>(value));
                return this;
            }

            @Override
            public Editor putInt(String key, int value) {
                pending.put(key, value);
                return this;
            }

            @Override
            public Editor putLong(String key, long value) {
                pending.put(key, value);
                return this;
            }

            @Override
            public Editor putFloat(String key, float value) {
                pending.put(key, value);
                return this;
            }

            @Override
            public Editor putBoolean(String key, boolean value) {
                pending.put(key, value);
                return this;
            }

            @Override
            public Editor remove(String key) {
                removed.add(key);
                return this;
            }

            @Override
            public Editor clear() {
                clear = true;
                return this;
            }

            @Override
            public boolean commit() {
                commits++;
                if (onCommit != null) onCommit.run();
                if (commitSucceeds || updateMemoryOnFailedCommit) updateMemory();
                if (afterCommit != null) afterCommit.run();
                return commitSucceeds;
            }

            @Override
            public void apply() {
                applies++;
                updateMemory();
            }

            private void updateMemory() {
                if (clear) values.clear();
                for (String key : removed) values.remove(key);
                for (Map.Entry<String, Object> entry : pending.entrySet()) {
                    if (entry.getValue() == null) values.remove(entry.getKey());
                    else values.put(entry.getKey(), entry.getValue());
                }
            }
        }
    }
}
