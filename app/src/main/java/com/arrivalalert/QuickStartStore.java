package com.arrivalalert;

import android.content.Context;
import android.content.SharedPreferences;

import com.arrivalalert.core.QuickStartWindow;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;

/** Independent, synchronous storage for ordered daily quick-start windows. */
final class QuickStartStore {
    static final String WINDOWS_KEY = "windows_v1";
    private static final Object LOCK = new Object();

    private final SharedPreferences preferences;
    private List<QuickStartWindow> windows = Collections.emptyList();
    private String problem;

    public QuickStartStore(Context context) {
        this(context.getSharedPreferences("quick_start_windows", Context.MODE_PRIVATE));
    }

    /** Package-visible for storage tests without an Android runtime. */
    QuickStartStore(SharedPreferences preferences) {
        if (preferences == null) throw new IllegalArgumentException("缺少本地存储");
        this.preferences = preferences;
        synchronized (LOCK) {
            readLocked();
        }
    }

    public List<QuickStartWindow> windows() {
        synchronized (LOCK) {
            return readLocked();
        }
    }

    public void save(QuickStartWindow window) {
        if (window == null) throw new IllegalArgumentException("缺少要保存的时间段");
        synchronized (LOCK) {
            List<QuickStartWindow> updated = new ArrayList<>(writableLocked());
            if (window.routeId() == null) throw new IllegalArgumentException("请为时间段选择一条线路");
            for (int i = 0; i < updated.size(); i++) {
                if (updated.get(i).id().equals(window.id())) {
                    updated.set(i, window);
                    writeLocked(updated);
                    return;
                }
            }
            updated.add(window);
            writeLocked(updated);
        }
    }

    public void delete(String id) {
        synchronized (LOCK) {
            List<QuickStartWindow> updated = new ArrayList<>(writableLocked());
            if (updated.removeIf(window -> window.id().equals(id))) {
                writeLocked(updated);
            }
        }
    }

    public boolean matches(int minuteOfDay) {
        return !matchingRouteIds(minuteOfDay).isEmpty();
    }

    /** Each bound route is offered once, in window order, even when its windows overlap. */
    public List<String> matchingRouteIds(int minuteOfDay) {
        synchronized (LOCK) {
            Set<String> routes = new LinkedHashSet<>();
            for (QuickStartWindow window : readLocked()) {
                if (window.routeId() != null && window.contains(minuteOfDay)) routes.add(window.routeId());
            }
            return Collections.unmodifiableList(new ArrayList<>(routes));
        }
    }

    /** A user-facing storage error; a non-null value also blocks all writes. */
    public String problem() {
        synchronized (LOCK) {
            readLocked();
            return problem;
        }
    }

    private List<QuickStartWindow> readLocked() {
        if (problem != null) return windows;
        try {
            windows = preferences.contains(WINDOWS_KEY)
                    ? decode(preferences.getString(WINDOWS_KEY, null))
                    : Collections.emptyList();
        } catch (RuntimeException e) {
            problem = "无法读取已保存的快捷启动时间段，原数据已保留。请恢复数据后重新启动应用。"
                    + detail(e);
        }
        return windows;
    }

    private List<QuickStartWindow> writableLocked() {
        List<QuickStartWindow> current = readLocked();
        if (problem != null) throw new IllegalStateException(problem);
        return current;
    }

    private void writeLocked(List<QuickStartWindow> updated) {
        String encoded = encode(updated);
        decode(encoded);
        try {
            if (!preferences.edit().putString(WINDOWS_KEY, encoded).commit()) {
                throw new IllegalStateException("本地存储未能确认写入成功");
            }
            String persisted = preferences.getString(WINDOWS_KEY, null);
            List<QuickStartWindow> verified = decode(persisted);
            if (!encoded.equals(persisted)) {
                throw new IllegalStateException("写入后的时间段数据与保存内容不一致");
            }
            windows = verified;
        } catch (RuntimeException e) {
            // A failed disk commit may still update the preferences' in-memory cache.
            // Keep the last verified snapshot and freeze this instance until restart.
            problem = "无法保存快捷启动时间段，请检查存储空间并重新启动应用后重试。" + detail(e);
            throw new IllegalStateException(problem, e);
        }
    }

    private static String encode(List<QuickStartWindow> windows) {
        try {
            JSONArray records = new JSONArray();
            for (QuickStartWindow window : windows) {
                records.put(new JSONObject().put("id", window.id())
                        .put("routeId", window.routeId())
                        .put("startMinute", window.startMinute()).put("endMinute", window.endMinute())
                        .put("enabled", window.enabled()));
            }
            return records.toString();
        } catch (JSONException e) {
            throw new IllegalArgumentException("无法编码快捷启动时间段", e);
        }
    }

    private static List<QuickStartWindow> decode(String json) {
        try {
            if (json == null || json.trim().isEmpty()) {
                throw new IllegalArgumentException("时间段 JSON 数据为空");
            }
            JSONTokener tokener = new JSONTokener(json);
            Object parsed = tokener.nextValue();
            if (tokener.nextClean() != 0) {
                throw new IllegalArgumentException("时间段 JSON 数据末尾包含多余内容");
            }
            if (!(parsed instanceof JSONArray)) {
                throw new IllegalArgumentException("时间段数据必须是数组");
            }
            JSONArray records = (JSONArray) parsed;
            List<QuickStartWindow> loaded = new ArrayList<>(records.length());
            Set<String> ids = new HashSet<>();
            for (int i = 0; i < records.length(); i++) {
                Object record = records.get(i);
                if (!(record instanceof JSONObject)) {
                    throw new IllegalArgumentException("第 " + (i + 1) + " 个时间段必须是对象");
                }
                JSONObject value = (JSONObject) record;
                QuickStartWindow window = value.has("routeId")
                        ? new QuickStartWindow(string(value, "id"), string(value, "routeId"),
                                integer(value, "startMinute"), integer(value, "endMinute"), bool(value, "enabled"))
                        : new QuickStartWindow(string(value, "id"), integer(value, "startMinute"),
                                integer(value, "endMinute"), bool(value, "enabled"));
                if (!ids.add(window.id())) {
                    throw new IllegalArgumentException("时间段 ID 不能重复：" + window.id());
                }
                loaded.add(window);
            }
            return Collections.unmodifiableList(loaded);
        } catch (JSONException | IllegalArgumentException e) {
            throw new IllegalArgumentException("无法读取时间段数据：" + e.getMessage(), e);
        }
    }

    private static String string(JSONObject json, String key) throws JSONException {
        Object value = json.get(key);
        if (!(value instanceof String)) throw new IllegalArgumentException("字段 " + key + " 必须是字符串");
        return (String) value;
    }

    private static int integer(JSONObject json, String key) throws JSONException {
        Object value = json.get(key);
        if (!(value instanceof Number)) throw new IllegalArgumentException("字段 " + key + " 必须是整数");
        double number = ((Number) value).doubleValue();
        if (!Double.isFinite(number) || number != Math.rint(number)
                || number < Integer.MIN_VALUE || number > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("字段 " + key + " 必须是有效整数");
        }
        return (int) number;
    }

    private static boolean bool(JSONObject json, String key) throws JSONException {
        Object value = json.get(key);
        if (!(value instanceof Boolean)) throw new IllegalArgumentException("字段 " + key + " 必须是布尔值");
        return (Boolean) value;
    }

    private static String detail(RuntimeException error) {
        return error.getMessage() == null ? "" : "\n" + error.getMessage();
    }
}
