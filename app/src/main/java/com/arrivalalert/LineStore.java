package com.arrivalalert;

import android.content.Context;
import android.content.SharedPreferences;

import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RoutePath;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Atomic local catalog storage. Old data is retained for recovery after migration. */
public final class LineStore {
    static final String LEGACY_KEY = "lines_v1";
    static final String CATALOG_KEY = "catalog_v2";
    private static final Object LOCK = new Object();

    private final SharedPreferences preferences;
    private final List<RouteMap> builtIns;
    private RouteCodec.Catalog catalog = new RouteCodec.Catalog(
            Collections.emptyList(), Collections.emptyList());
    private String problem;

    public LineStore(Context context) {
        this(context.getSharedPreferences("local_metro_lines", Context.MODE_PRIVATE), BuiltInMaps.load(context));
    }

    /** Package-visible for storage tests without an Android runtime or bundled defaults. */
    LineStore(SharedPreferences preferences) {
        this(preferences, Collections.emptyList());
    }

    /** Package-visible for deterministic seeding tests without an Android asset manager. */
    LineStore(SharedPreferences preferences, List<RouteMap> builtIns) {
        if (preferences == null) throw new IllegalArgumentException("缺少本地存储");
        this.preferences = preferences;
        this.builtIns = new RouteCodec.Catalog(builtIns, Collections.emptyList()).maps();
        for (RouteMap map : this.builtIns) {
            if (!BuiltInMaps.isBuiltIn(map)) throw new IllegalArgumentException("不支持的内置线路图");
        }
        synchronized (LOCK) {
            readLocked();
        }
    }

    public List<RouteMap> maps() {
        synchronized (LOCK) {
            return readLocked().maps();
        }
    }

    public RouteMap findMap(String id) {
        synchronized (LOCK) {
            return findMap(readLocked(), id);
        }
    }

    public List<RoutePath> routes() {
        synchronized (LOCK) {
            return readLocked().routes();
        }
    }

    public RoutePath findRoute(String id) {
        synchronized (LOCK) {
            for (RoutePath route : readLocked().routes()) {
                if (route.id().equals(id)) return route;
            }
            return null;
        }
    }

    public void saveMap(RouteMap map) {
        if (map == null) throw new IllegalArgumentException("缺少要保存的线路图");
        synchronized (LOCK) {
            RouteCodec.Catalog current = writableLocked();
            requireEditableMap(findMap(current, map.id()));
            requireEditableMap(map);
            for (RoutePath route : current.routes()) {
                if (!route.mapId().equals(map.id())) continue;
                try {
                    route.toLine(map);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("无法修改线路图：线路“" + route.name()
                            + "”仍在使用其中的地点或连接，请先调整该线路。", e);
                }
            }
            List<RouteMap> maps = new ArrayList<>(current.maps());
            putMap(maps, map);
            writeLocked(new RouteCodec.Catalog(maps, current.routes()));
        }
    }

    public void saveRoute(RoutePath route) {
        if (route == null) throw new IllegalArgumentException("缺少要保存的线路");
        synchronized (LOCK) {
            RouteCodec.Catalog current = writableLocked();
            List<RoutePath> routes = new ArrayList<>(current.routes());
            putRoute(routes, route);
            writeLocked(new RouteCodec.Catalog(current.maps(), routes));
        }
    }

    public void deleteMap(String id) {
        synchronized (LOCK) {
            RouteCodec.Catalog current = writableLocked();
            requireEditableMap(findMap(current, id));
            for (RoutePath route : current.routes()) {
                if (route.mapId().equals(id)) {
                    throw new IllegalArgumentException("无法删除线路图：线路“" + route.name()
                            + "”仍在使用它，请先删除或调整该线路。");
                }
            }
            List<RouteMap> maps = new ArrayList<>(current.maps());
            if (maps.removeIf(map -> map.id().equals(id))) {
                writeLocked(new RouteCodec.Catalog(maps, current.routes()));
            }
        }
    }

    public void deleteRoute(String id) {
        synchronized (LOCK) {
            RouteCodec.Catalog current = writableLocked();
            List<RoutePath> routes = new ArrayList<>(current.routes());
            if (routes.removeIf(route -> route.id().equals(id))) {
                writeLocked(new RouteCodec.Catalog(current.maps(), routes));
            }
        }
    }

    /** A user-facing read error; a non-null value also blocks all writes. */
    public String problem() {
        synchronized (LOCK) {
            readLocked();
            return problem;
        }
    }

    /** Compatibility for callers that still consume an ordered station list. */
    public List<MetroLine> list() {
        synchronized (LOCK) {
            RouteCodec.Catalog current = readLocked();
            List<MetroLine> lines = new ArrayList<>(current.routes().size());
            for (RoutePath route : current.routes()) {
                lines.add(route.toLine(findMap(current, route.mapId())));
            }
            return lines;
        }
    }

    public MetroLine find(String id) {
        synchronized (LOCK) {
            RouteCodec.Catalog current = readLocked();
            for (RoutePath route : current.routes()) {
                if (route.id().equals(id)) return route.toLine(findMap(current, route.mapId()));
            }
            return null;
        }
    }

    /** Saves a legacy chain as a graph and path in the same catalog commit. */
    public void save(MetroLine line) {
        RouteCodec.Catalog converted = RouteCodec.fromLegacyLine(line);
        synchronized (LOCK) {
            RouteCodec.Catalog current = writableLocked();
            List<RouteMap> maps = new ArrayList<>(current.maps());
            List<RoutePath> routes = new ArrayList<>(current.routes());
            putMap(maps, converted.maps().get(0));
            putRoute(routes, converted.routes().get(0));
            writeLocked(new RouteCodec.Catalog(maps, routes));
        }
    }

    public void delete(String id) {
        deleteRoute(id);
    }

    private RouteCodec.Catalog readLocked() {
        if (problem != null) return catalog;
        try {
            RouteCodec.Catalog loaded;
            boolean migrating = false;
            if (preferences.contains(CATALOG_KEY)) {
                loaded = RouteCodec.decodeCatalog(preferences.getString(CATALOG_KEY, null));
            } else if (preferences.contains(LEGACY_KEY)) {
                loaded = RouteCodec.migrateLegacy(preferences.getString(LEGACY_KEY, null));
                migrating = true;
            } else {
                loaded = new RouteCodec.Catalog(Collections.emptyList(), Collections.emptyList());
            }
            RouteCodec.Catalog seeded = mergeBuiltIns(loaded);
            if (migrating || seeded != loaded) {
                // Migration and missing built-ins share one verified snapshot. A failed write
                // must not expose either migrated records or unconfirmed bundled defaults.
                writeLocked(seeded);
            } else {
                catalog = loaded;
            }
        } catch (RuntimeException e) {
            if (problem == null) {
                problem = "无法读取已保存的线路数据，原数据已保留。请恢复数据后重新启动应用。"
                        + detail(e);
            }
        }
        return catalog;
    }

    private RouteCodec.Catalog mergeBuiltIns(RouteCodec.Catalog loaded) {
        List<RouteMap> maps = null;
        for (RouteMap map : builtIns) {
            RouteMap existing = findMap(loaded, map.id());
            if (existing != null && RouteCodec.encodeMap(existing).equals(RouteCodec.encodeMap(map))) continue;
            if (maps == null) maps = new ArrayList<>(loaded.maps());
            if (existing == null) maps.add(map);
            else maps.set(maps.indexOf(existing), map);
        }
        return maps == null ? loaded : new RouteCodec.Catalog(maps, loaded.routes());
    }

    private static void requireEditableMap(RouteMap map) {
        if (BuiltInMaps.isBuiltIn(map)) {
            throw new IllegalArgumentException("内置线路图为只读，可查看或摘取线路。");
        }
    }

    private RouteCodec.Catalog writableLocked() {
        RouteCodec.Catalog current = readLocked();
        if (problem != null) throw new IllegalStateException(problem);
        return current;
    }

    private void writeLocked(RouteCodec.Catalog updated) {
        String encoded = RouteCodec.encodeCatalog(updated.maps(), updated.routes());
        RouteCodec.decodeCatalog(encoded);
        try {
            if (!preferences.edit().putString(CATALOG_KEY, encoded).commit()) {
                throw new IllegalStateException("本地存储未能确认写入成功");
            }
            String persisted = preferences.getString(CATALOG_KEY, null);
            RouteCodec.Catalog verified = RouteCodec.decodeCatalog(persisted);
            if (!encoded.equals(persisted)) {
                throw new IllegalStateException("写入后的线路数据与保存内容不一致");
            }
            catalog = verified;
        } catch (RuntimeException e) {
            // A failed commit may still update SharedPreferences' in-memory cache. Freeze this
            // instance instead of treating that unconfirmed cache as safely persisted data.
            problem = "无法保存线路数据，请检查存储空间并重新启动应用后重试。" + detail(e);
            throw new IllegalStateException(problem, e);
        }
    }

    private static RouteMap findMap(RouteCodec.Catalog catalog, String id) {
        for (RouteMap map : catalog.maps()) {
            if (map.id().equals(id)) return map;
        }
        return null;
    }

    private static void putMap(List<RouteMap> maps, RouteMap updated) {
        for (int i = 0; i < maps.size(); i++) {
            if (maps.get(i).id().equals(updated.id())) {
                maps.set(i, updated);
                return;
            }
        }
        maps.add(updated);
    }

    private static void putRoute(List<RoutePath> routes, RoutePath updated) {
        for (int i = 0; i < routes.size(); i++) {
            if (routes.get(i).id().equals(updated.id())) {
                routes.set(i, updated);
                return;
            }
        }
        routes.add(updated);
    }

    private static String detail(RuntimeException error) {
        return error.getMessage() == null ? "" : "\n" + error.getMessage();
    }
}
