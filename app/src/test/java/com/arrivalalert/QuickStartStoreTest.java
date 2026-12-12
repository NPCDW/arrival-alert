package com.arrivalalert;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import com.arrivalalert.core.QuickStartWindow;

import org.json.JSONArray;
import org.json.JSONException;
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

public final class QuickStartStoreTest {
    @Test
    public void emptyStorageIsUsableWithoutWritesAndRejectsMissingInputs() {
        FakePreferences preferences = new FakePreferences();
        QuickStartStore store = new QuickStartStore(preferences);
        assertNull(store.problem());
        assertTrue(store.windows().isEmpty());
        assertFalse(store.matches(480));
        assertThrows(UnsupportedOperationException.class, () -> store.windows().add(morning()));
        assertThrows(IllegalArgumentException.class, () -> store.save(null));
        assertThrows(IllegalArgumentException.class, () -> new QuickStartStore((SharedPreferences) null));
        store.delete("missing");
        assertEquals(0, preferences.commits);
        assertEquals(0, preferences.applies);
        assertTrue(preferences.values.isEmpty());
        assertNull(store.problem());
    }

    @Test
    public void savesOneCompleteSnapshotPerCommitAndReopensInSavedOrder() throws Exception {
        FakePreferences preferences = new FakePreferences();
        preferences.values.put("catalog_v2", "unrelated line data");
        preferences.values.put("lines_v1", "unrelated legacy data");
        QuickStartStore store = new QuickStartStore(preferences);
        List<QuickStartWindow> empty = store.windows();
        QuickStartWindow first = new QuickStartWindow("morning\"\\\n通勤", "route-home", 480, 600, true);
        preferences.onCommit = () -> assertFalse(preferences.contains(QuickStartStore.WINDOWS_KEY));
        store.save(first);
        preferences.onCommit = null;
        store.save(new QuickStartWindow("night", "route-home", 1380, 90, false));

        assertEquals(2, preferences.commits);
        assertEquals(0, preferences.applies);
        assertEquals(2, preferences.readBacks);
        assertTrue(empty.isEmpty());
        List<QuickStartWindow> saved = store.windows();
        assertThrows(UnsupportedOperationException.class, () -> saved.clear());
        assertThrows(UnsupportedOperationException.class, () -> saved.set(0, morning()));
        JSONArray json = new JSONArray(preferences.getString(QuickStartStore.WINDOWS_KEY, null));
        assertEquals(2, json.length());
        JSONObject firstRecord = json.getJSONObject(0);
        assertEquals(first.id(), firstRecord.get("id"));
        assertEquals("route-home", firstRecord.get("routeId"));
        assertTrue(firstRecord.get("startMinute") instanceof Number);
        assertTrue(firstRecord.get("enabled") instanceof Boolean);
        assertEquals(480, firstRecord.getInt("startMinute"));
        assertEquals(600, firstRecord.getInt("endMinute"));
        assertFalse(json.getJSONObject(1).getBoolean("enabled"));
        QuickStartStore reopened = new QuickStartStore(preferences);
        assertNull(reopened.problem());
        assertEquals(Arrays.asList(first.id(), "night"), ids(reopened.windows()));
        assertWindow(reopened.windows().get(0), first.id(), 480, 600, true);
        assertEquals("route-home", reopened.windows().get(0).routeId());
        assertWindow(reopened.windows().get(1), "night", 1380, 90, false);
        assertEquals(2, preferences.commits);
        assertEquals("unrelated line data", preferences.values.get("catalog_v2"));
        assertEquals("unrelated legacy data", preferences.values.get("lines_v1"));
        assertEquals(new HashSet<>(Arrays.asList("catalog_v2", "lines_v1", QuickStartStore.WINDOWS_KEY)),
                preferences.values.keySet());
    }

    @Test
    public void editsKeepPositionDeletesPersistAndOlderSnapshotsStayUnchanged() {
        FakePreferences preferences = new FakePreferences();
        QuickStartStore store = new QuickStartStore(preferences);
        store.save(new QuickStartWindow("late", "route-home", 900, 960, true));
        store.save(morning());
        store.save(new QuickStartWindow("night", "route-home", 1380, 90, true));
        List<QuickStartWindow> original = store.windows();
        store.save(new QuickStartWindow("morning", "route-home", 500, 650, false));
        assertEquals(Arrays.asList("late", "morning", "night"), ids(store.windows()));
        assertWindow(store.windows().get(1), "morning", 500, 650, false);
        assertWindow(original.get(1), "morning", 480, 600, true);
        assertFalse(store.matches(550));
        store.delete("late");
        store.delete("missing");
        assertEquals(5, preferences.commits);
        assertEquals(Arrays.asList("morning", "night"), ids(new QuickStartStore(preferences).windows()));
        assertEquals(Arrays.asList("late", "morning", "night"), ids(original));
        store.save(new QuickStartWindow("late", "route-home", 960, 1020, true));
        assertEquals(Arrays.asList("morning", "night", "late"), ids(store.windows()));
        store.delete("morning");
        store.delete("night");
        store.delete("late");
        QuickStartStore reopened = new QuickStartStore(preferences);
        assertTrue(reopened.windows().isEmpty());
        assertFalse(reopened.matches(1000));
        assertNull(reopened.problem());
        assertEquals("[]", preferences.getString(QuickStartStore.WINDOWS_KEY, null));
    }

    @Test
    public void matchesUnionOfOverlappingEnabledWindowsAndHonorsAllBoundaries() {
        FakePreferences preferences = new FakePreferences();
        QuickStartStore store = new QuickStartStore(preferences);
        store.save(morning());
        store.save(new QuickStartWindow("overlap", "route-home", 570, 660, true));
        store.save(new QuickStartWindow("night", "route-home", 1380, 90, true));
        store.save(new QuickStartWindow("disabled", "route-home", 660, 1380, false));
        for (int minute = 0; minute < 1440; minute++) {
            boolean expected = minute < 90 || (minute >= 480 && minute < 660) || minute >= 1380;
            assertEquals("minute " + minute, expected, store.matches(minute));
        }
        for (int minute : new int[] {Integer.MIN_VALUE, -1, 1440, Integer.MAX_VALUE}) {
            assertFalse(store.matches(minute));
        }
        assertEquals(Arrays.asList("morning", "overlap", "night", "disabled"), ids(store.windows()));
        assertEquals(4, preferences.commits);
        assertEquals(0, preferences.applies);
    }

    @Test
    public void multipleInstancesReloadBeforeMutationsToPreserveEachOthersChanges() {
        FakePreferences preferences = new FakePreferences();
        QuickStartStore first = new QuickStartStore(preferences);
        QuickStartStore second = new QuickStartStore(preferences);
        first.save(morning());
        second.save(new QuickStartWindow("night", "route-home", 1380, 90, true));
        first.save(morning().withEnabled(false));
        assertEquals(Arrays.asList("morning", "night"), ids(second.windows()));
        assertFalse(second.matches(500));
        assertTrue(first.matches(0));
        second.delete("night");
        assertEquals(Collections.singletonList("morning"), ids(first.windows()));
        first.delete("morning");
        assertTrue(second.windows().isEmpty());
        assertEquals(5, preferences.commits);
    }

    @Test
    public void matchesOnlyBoundRoutesForCurrentTimeAndDeduplicatesOverlappingWindows() {
        QuickStartStore store = new QuickStartStore(new FakePreferences());
        store.save(new QuickStartWindow("work", "to-work", 480, 600, true));
        store.save(new QuickStartWindow("work-overlap", "to-work", 540, 660, true));
        store.save(new QuickStartWindow("school", "to-school", 570, 630, true));
        store.save(new QuickStartWindow("home", "to-home", 1020, 1140, true));
        store.save(new QuickStartWindow("disabled", "disabled-route", 480, 660, false));
        store.save(new QuickStartWindow("night", "night-route", 1380, 90, true));
        assertTrue(store.matchingRouteIds(479).isEmpty());
        assertEquals(Collections.singletonList("to-work"), store.matchingRouteIds(480));
        assertEquals(Arrays.asList("to-work", "to-school"), store.matchingRouteIds(570));
        assertEquals(Arrays.asList("to-work", "to-school"), store.matchingRouteIds(600));
        assertEquals(Collections.singletonList("to-work"), store.matchingRouteIds(630));
        assertTrue(store.matchingRouteIds(660).isEmpty());
        assertEquals(Collections.singletonList("to-home"), store.matchingRouteIds(1020));
        assertEquals(Collections.singletonList("night-route"), store.matchingRouteIds(1439));
        assertEquals(Collections.singletonList("night-route"), store.matchingRouteIds(0));
        assertTrue(store.matchingRouteIds(90).isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> store.matchingRouteIds(570).clear());
        store.save(new QuickStartWindow("work", "replacement-route", 480, 600, true));
        assertEquals(Collections.singletonList("replacement-route"), store.matchingRouteIds(500));
        store.delete("work");
        assertTrue(store.matchingRouteIds(500).isEmpty());
    }

    @Test
    public void legacyWindowsRemainUnboundUntilExplicitAssignmentWithoutChangingTheirTimes() throws Exception {
        FakePreferences preferences = new FakePreferences();
        JSONObject legacy = record();
        legacy.remove("routeId");
        String original = snapshot(legacy);
        preferences.values.put(QuickStartStore.WINDOWS_KEY, original);
        QuickStartStore store = new QuickStartStore(preferences);
        assertNull(store.problem());
        assertWindow(store.windows().get(0), "morning", 480, 600, true);
        assertNull(store.windows().get(0).routeId());
        assertFalse(store.matches(500));
        assertEquals(original, preferences.values.get(QuickStartStore.WINDOWS_KEY));
        assertEquals(0, preferences.commits);
        assertThrows(IllegalArgumentException.class, () -> store.save(store.windows().get(0)));
        store.save(new QuickStartWindow("night", "night-route", 1380, 90, true));
        QuickStartStore reopened = new QuickStartStore(preferences);
        assertNull(reopened.windows().get(0).routeId());
        assertFalse(reopened.matches(500));
        reopened.save(morning());
        assertEquals(Arrays.asList("morning", "night"), ids(reopened.windows()));
        assertEquals(Collections.singletonList("route-home"), new QuickStartStore(preferences).matchingRouteIds(500));
    }

    @Test
    public void malformedJsonAndWrongPreferenceTypesAreRetainedAndBlockEveryWrite() {
        for (Object corrupt : Arrays.asList(null, 7, true, "", "[", "{}", "null", "\"[]\"",
                "[] trailing", "[] []", "[null]", "[7]", "[[]]")) {
            assertInvalid(corrupt);
        }
    }

    @Test
    public void missingFieldsWrongJsonTypesAndInvalidValuesRejectTheWholeSnapshot() throws Exception {
        for (String key : Arrays.asList("id", "startMinute", "endMinute", "enabled")) {
            JSONObject missing = record();
            missing.remove(key);
            assertInvalid(snapshot(missing));
        }
        for (Object invalid : Arrays.asList(7, false, JSONObject.NULL, "", " \u3000\u00a0 ")) {
            assertInvalid(snapshot(record().put("id", invalid)));
            assertInvalid(snapshot(record().put("routeId", invalid)));
        }
        for (String key : Arrays.asList("startMinute", "endMinute")) {
            for (Object invalid : Arrays.asList("500", true, JSONObject.NULL, 1.5, -1, 1440,
                    4294967296L, new JSONObject(), new JSONArray())) {
                assertInvalid(snapshot(record().put(key, invalid)));
            }
        }
        for (Object invalid : Arrays.asList("true", "false", 1, JSONObject.NULL,
                new JSONObject(), new JSONArray())) {
            assertInvalid(snapshot(record().put("enabled", invalid)));
        }
        assertInvalid(snapshot(record().put("endMinute", 480)));
        assertInvalid(snapshot(record().put("endMinute", 480).put("enabled", false)));
        assertInvalid(new JSONArray().put(record()).put(record().put("id", "bad")
                .put("startMinute", "480")).toString());
    }

    @Test
    public void duplicateIdsIncludingNormalizedIdsRejectTheWholeSnapshot() throws Exception {
        for (String duplicate : Arrays.asList("morning", " \u3000morning\u00a0 ")) {
            assertInvalid(new JSONArray().put(record()).put(record().put("id", duplicate)
                    .put("startMinute", 900).put("endMinute", 960).put("enabled", false)).toString());
        }
    }

    @Test
    public void newlyDetectedCorruptionKeepsLastValidSnapshotAndStaysBlockedUntilReopened() {
        FakePreferences preferences = savedPreferences();
        QuickStartStore store = new QuickStartStore(preferences);
        List<QuickStartWindow> saved = store.windows();
        preferences.values.put(QuickStartStore.WINDOWS_KEY, "damaged data");
        assertNotNull(store.problem());
        assertWindow(store.windows().get(0), "morning", 480, 600, true);
        assertTrue(store.matches(500));
        assertWritesBlocked(store);
        assertEquals("damaged data", preferences.values.get(QuickStartStore.WINDOWS_KEY));
        preferences.values.put(QuickStartStore.WINDOWS_KEY, "[]");
        assertNotNull(store.problem());
        assertWritesBlocked(store);
        assertEquals(Collections.singletonList("morning"), ids(saved));
        assertEquals(Collections.singletonList("morning"), ids(store.windows()));
        assertTrue(new QuickStartStore(preferences).windows().isEmpty());
        assertEquals(0, preferences.commits);
    }

    @Test
    public void failedSaveOrDeleteCommitThrowsAndNeverPublishesUnconfirmedMemory() {
        for (boolean updateMemory : new boolean[] {false, true}) {
            for (boolean deleting : new boolean[] {false, true}) {
                FakePreferences preferences = savedPreferences();
                QuickStartStore store = new QuickStartStore(preferences);
                String original = preferences.getString(QuickStartStore.WINDOWS_KEY, null);
                preferences.commitSucceeds = false;
                preferences.updateMemoryOnFailedCommit = updateMemory;
                IllegalStateException error = assertThrows(IllegalStateException.class, () -> {
                    if (deleting) store.delete("morning");
                    else store.save(morning().withEnabled(false));
                });
                assertTrue(error.getMessage().contains("无法保存"));
                assertNotNull(error.getCause());
                assertNotNull(store.problem());
                assertWindow(store.windows().get(0), "morning", 480, 600, true);
                assertTrue(store.matches(500));
                if (updateMemory) assertFalse(original.equals(preferences.values.get(QuickStartStore.WINDOWS_KEY)));
                else assertEquals(original, preferences.values.get(QuickStartStore.WINDOWS_KEY));
                preferences.commitSucceeds = true;
                assertWritesBlocked(store);
                assertEquals(1, preferences.commits);
                assertEquals(0, preferences.applies);
            }
        }
    }

    @Test
    public void corruptMissingOrDifferentReadBackAfterSuccessfulCommitFreezesLastValidSnapshot() {
        for (Object readBack : Arrays.asList("corrupt read-back", "[]", 7, null)) {
            FakePreferences preferences = savedPreferences();
            QuickStartStore store = new QuickStartStore(preferences);
            preferences.afterCommit = () -> preferences.values.put(QuickStartStore.WINDOWS_KEY, readBack);
            assertThrows(IllegalStateException.class, () -> store.save(morning().withEnabled(false)));
            assertNotNull(store.problem());
            assertWindow(store.windows().get(0), "morning", 480, 600, true);
            assertWritesBlocked(store);
            assertEquals(1, preferences.commits);
            assertEquals(1, preferences.readBacks);
            assertEquals(0, preferences.applies);
        }
    }

    @Test
    public void storageReadEditAndCommitExceptionsAreReportedAndBlockFurtherWrites() {
        FakePreferences unreadablePreferences = savedPreferences();
        Object original = unreadablePreferences.values.get(QuickStartStore.WINDOWS_KEY);
        unreadablePreferences.readFailure = new IllegalStateException("读取故障");
        QuickStartStore unreadable = new QuickStartStore(unreadablePreferences);
        assertTrue(unreadable.problem().contains("读取故障"));
        assertTrue(unreadable.windows().isEmpty());
        assertWritesBlocked(unreadable);
        assertEquals(original, unreadablePreferences.values.get(QuickStartStore.WINDOWS_KEY));
        assertEquals(0, unreadablePreferences.commits);

        for (boolean duringCommit : new boolean[] {false, true}) {
            FakePreferences preferences = savedPreferences();
            QuickStartStore store = new QuickStartStore(preferences);
            if (duringCommit) preferences.commitFailure = new IllegalStateException("写入故障");
            else preferences.editFailure = new IllegalStateException("写入故障");
            IllegalStateException error = assertThrows(IllegalStateException.class,
                    () -> store.save(morning().withEnabled(false)));
            assertTrue(error.getMessage().contains("写入故障"));
            assertNotNull(store.problem());
            assertWindow(store.windows().get(0), "morning", 480, 600, true);
            assertWritesBlocked(store);
            assertEquals(original, preferences.values.get(QuickStartStore.WINDOWS_KEY));
            assertEquals(0, preferences.applies);
        }
    }

    private static QuickStartWindow morning() {
        return new QuickStartWindow("morning", "route-home", 480, 600, true);
    }

    private static JSONObject record() throws JSONException {
        return new JSONObject().put("id", "morning").put("routeId", "route-home").put("startMinute", 480)
                .put("endMinute", 600).put("enabled", true);
    }

    private static String snapshot(JSONObject record) {
        return new JSONArray().put(record).toString();
    }

    private static FakePreferences savedPreferences() {
        FakePreferences preferences = new FakePreferences();
        preferences.values.put(QuickStartStore.WINDOWS_KEY,
                "[{\"id\":\"morning\",\"routeId\":\"route-home\",\"startMinute\":480,\"endMinute\":600,\"enabled\":true}]");
        return preferences;
    }

    private static List<String> ids(List<QuickStartWindow> windows) {
        List<String> result = new ArrayList<>();
        for (QuickStartWindow window : windows) result.add(window.id());
        return result;
    }

    private static void assertWindow(QuickStartWindow window, String id, int start, int end, boolean enabled) {
        assertEquals(id, window.id());
        assertEquals(start, window.startMinute());
        assertEquals(end, window.endMinute());
        assertEquals(enabled, window.enabled());
    }

    private static void assertInvalid(Object raw) {
        FakePreferences preferences = new FakePreferences();
        preferences.values.put(QuickStartStore.WINDOWS_KEY, raw);
        preferences.values.put("unrelated", "keep me");
        QuickStartStore store = new QuickStartStore(preferences);
        assertNotNull("corrupt data " + raw, store.problem());
        assertTrue(store.problem().contains("原数据已保留"));
        assertTrue(store.windows().isEmpty());
        assertFalse(store.matches(500));
        assertWritesBlocked(store);
        assertEquals(raw, preferences.values.get(QuickStartStore.WINDOWS_KEY));
        assertEquals("keep me", preferences.values.get("unrelated"));
        assertEquals(0, preferences.commits);
        assertEquals(0, preferences.applies);
    }

    private static void assertWritesBlocked(QuickStartStore store) {
        assertThrows(IllegalStateException.class, () -> store.save(morning()));
        assertThrows(IllegalStateException.class, () -> store.delete("morning"));
        assertThrows(IllegalStateException.class, () -> store.delete("missing"));
    }

    /** Models a failed disk commit that can still replace the in-memory values. */
    private static final class FakePreferences implements SharedPreferences {
        final Map<String, Object> values = new HashMap<>();
        int commits;
        int applies;
        int readBacks;
        boolean pendingReadBack;
        boolean commitSucceeds = true;
        boolean updateMemoryOnFailedCommit;
        RuntimeException readFailure;
        RuntimeException editFailure;
        RuntimeException commitFailure;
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
            if (pendingReadBack && QuickStartStore.WINDOWS_KEY.equals(key)) {
                readBacks++;
                pendingReadBack = false;
            }
            Object value = values.get(key);
            return value == null ? defaultValue : (String) value;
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
            if (editFailure != null) throw editFailure;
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
            private final Set<String> removed = new HashSet<>();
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
                if (commitFailure != null) throw commitFailure;
                if (onCommit != null) onCommit.run();
                if (commitSucceeds || updateMemoryOnFailedCommit) updateMemory();
                pendingReadBack = true;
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
