package com.arrivalalert;

import com.arrivalalert.core.MetroLine;
import com.arrivalalert.core.RidePlan;
import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RoutePath;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** JSON snapshots shared by persistent storage, editor drafts and service intents. */
public final class RouteCodec {
    public static final int VERSION = 2;

    private RouteCodec() {}

    /** A validated, immutable collection with all route references resolved. */
    public static final class Catalog {
        private final List<RouteMap> maps;
        private final List<RoutePath> routes;

        public Catalog(List<RouteMap> maps, List<RoutePath> routes) {
            if (maps == null || routes == null) {
                throw new IllegalArgumentException("线路图和线路列表不能为空");
            }
            this.maps = Collections.unmodifiableList(new ArrayList<>(maps));
            this.routes = Collections.unmodifiableList(new ArrayList<>(routes));
            Map<String, RouteMap> byId = new HashMap<>();
            for (RouteMap map : this.maps) {
                if (map == null || byId.put(map.id(), map) != null) {
                    throw new IllegalArgumentException("线路图为空或 ID 重复");
                }
            }
            Set<String> routeIds = new HashSet<>();
            for (RoutePath route : this.routes) {
                if (route == null || !routeIds.add(route.id())) {
                    throw new IllegalArgumentException("线路为空或 ID 重复");
                }
                RouteMap map = byId.get(route.mapId());
                if (map == null) {
                    throw new IllegalArgumentException("线路“" + route.name() + "”引用的线路图不存在");
                }
                try {
                    route.toLine(map);
                } catch (IllegalArgumentException e) {
                    throw invalid("线路“" + route.name() + "”的地点或连接无效", e);
                }
            }
        }

        public List<RouteMap> maps() {
            return maps;
        }

        public List<RoutePath> routes() {
            return routes;
        }
    }

    public static String encodeMap(RouteMap map) {
        try {
            return mapJson(map).toString();
        } catch (JSONException | IllegalArgumentException e) {
            throw invalid("无法编码线路图", e);
        }
    }

    public static RouteMap decodeMap(String json) {
        try {
            return readMap(object(parse(json), "线路图"));
        } catch (JSONException | IllegalArgumentException e) {
            throw invalid("无法读取线路图", e);
        }
    }

    public static String encodePath(RoutePath path) {
        try {
            return pathJson(path).toString();
        } catch (JSONException | IllegalArgumentException e) {
            throw invalid("无法编码线路", e);
        }
    }

    /** Decodes a draft's structure; use the overload with a map to verify references. */
    public static RoutePath decodePath(String json) {
        try {
            return readPath(object(parse(json), "线路"));
        } catch (JSONException | IllegalArgumentException e) {
            throw invalid("无法读取线路", e);
        }
    }

    public static RoutePath decodePath(String json, RouteMap map) {
        RoutePath path = decodePath(json);
        try {
            if (map == null) throw new IllegalArgumentException("缺少线路图");
            path.toLine(map);
            return path;
        } catch (IllegalArgumentException e) {
            throw invalid("线路与线路图不匹配", e);
        }
    }

    public static String encodeCatalog(List<RouteMap> maps, List<RoutePath> routes) {
        Catalog catalog = new Catalog(maps, routes);
        try {
            JSONArray mapArray = new JSONArray();
            for (RouteMap map : catalog.maps()) mapArray.put(mapJson(map));
            JSONArray routeArray = new JSONArray();
            for (RoutePath route : catalog.routes()) routeArray.put(pathJson(route));
            return new JSONObject().put("version", VERSION)
                    .put("maps", mapArray).put("routes", routeArray).toString();
        } catch (JSONException | IllegalArgumentException e) {
            throw invalid("无法编码线路数据", e);
        }
    }

    public static Catalog decodeCatalog(String json) {
        try {
            JSONObject root = object(parse(json), "线路数据");
            requireVersion(root);
            JSONArray mapArray = array(root, "maps");
            List<RouteMap> maps = new ArrayList<>(mapArray.length());
            for (int i = 0; i < mapArray.length(); i++) {
                try {
                    maps.add(readMap(object(mapArray.get(i), "线路图")));
                } catch (JSONException | IllegalArgumentException e) {
                    throw invalid("第 " + (i + 1) + " 张线路图无效", e);
                }
            }
            JSONArray routeArray = array(root, "routes");
            List<RoutePath> routes = new ArrayList<>(routeArray.length());
            for (int i = 0; i < routeArray.length(); i++) {
                try {
                    routes.add(readPath(object(routeArray.get(i), "线路")));
                } catch (JSONException | IllegalArgumentException e) {
                    throw invalid("第 " + (i + 1) + " 条线路无效", e);
                }
            }
            return new Catalog(maps, routes);
        } catch (JSONException | IllegalArgumentException e) {
            throw invalid("无法读取线路数据", e);
        }
    }

    /** Includes the entire graph and ordered path, so later edits cannot alter this ride. */
    public static String encodePlan(RidePlan plan) {
        if (plan == null) throw new IllegalArgumentException("缺少监测行程");
        try {
            RouteMap map = plan.map();
            RoutePath path = plan.route();
            if (map == null && path == null) {
                Catalog legacy = fromLegacyLine(plan.line());
                map = legacy.maps().get(0);
                path = legacy.routes().get(0);
            }
            if (map == null || path == null) {
                throw new IllegalArgumentException("监测行程缺少线路图或线路");
            }
            new RidePlan(map, path, plan.origin(), plan.direction(), plan.target());
            return new JSONObject().put("version", VERSION)
                    .put("map", mapJson(map)).put("path", pathJson(path))
                    .put("origin", plan.origin()).put("direction", plan.direction().name())
                    .put("target", plan.target()).toString();
        } catch (JSONException | IllegalArgumentException e) {
            throw invalid("无法编码监测行程", e);
        }
    }

    public static RidePlan decodePlan(String json) {
        try {
            JSONObject root = object(parse(json), "监测行程");
            requireVersion(root);
            RouteMap map = readMap(object(root.get("map"), "线路图"));
            RoutePath path = readPath(object(root.get("path"), "线路"));
            path.toLine(map);
            return new RidePlan(map, path, integer(root, "origin"),
                    RidePlan.Direction.valueOf(string(root, "direction")), integer(root, "target"));
        } catch (JSONException | IllegalArgumentException e) {
            throw invalid("无法读取监测行程", e);
        }
    }

    /** Every legacy record must be valid before any new storage is written. */
    static Catalog migrateLegacy(String json) {
        try {
            Object parsed = parse(json);
            if (!(parsed instanceof JSONArray)) {
                throw new IllegalArgumentException("旧线路数据必须是数组");
            }
            JSONArray records = (JSONArray) parsed;
            List<RouteMap> maps = new ArrayList<>(records.length());
            List<RoutePath> routes = new ArrayList<>(records.length());
            for (int i = 0; i < records.length(); i++) {
                try {
                    JSONObject record = object(records.get(i), "旧线路");
                    List<String> stations = strings(array(record, "stations"), "stations");
                    Catalog line = fromLegacyLine(new MetroLine(string(record, "id"),
                            string(record, "name"), stations));
                    maps.addAll(line.maps());
                    routes.addAll(line.routes());
                } catch (JSONException | IllegalArgumentException e) {
                    throw invalid("第 " + (i + 1) + " 条旧线路无效", e);
                }
            }
            return new Catalog(maps, routes);
        } catch (JSONException | IllegalArgumentException e) {
            throw invalid("无法迁移旧线路数据", e);
        }
    }

    static Catalog fromLegacyLine(MetroLine line) {
        if (line == null) throw new IllegalArgumentException("缺少旧线路");
        String mapId = "legacy-map:" + line.id();
        List<RouteMap.Place> places = new ArrayList<>();
        List<RouteMap.Link> links = new ArrayList<>();
        List<String> placeIds = new ArrayList<>();
        List<String> linkIds = new ArrayList<>();
        for (int i = 0; i < line.stationCount(); i++) {
            String placeId = "legacy-place:" + line.id() + ":" + i;
            places.add(new RouteMap.Place(placeId, line.stationName(i), i * 140f, 0f));
            placeIds.add(placeId);
            if (i > 0) {
                String linkId = "legacy-link:" + line.id() + ":" + (i - 1);
                links.add(new RouteMap.Link(linkId, placeIds.get(i - 1), placeId));
                linkIds.add(linkId);
            }
        }
        RouteMap map = new RouteMap(mapId, line.name(), places, links);
        RoutePath path = new RoutePath(line.id(), line.name(), mapId,
                placeIds, linkIds, Collections.emptyList());
        return new Catalog(Collections.singletonList(map), Collections.singletonList(path));
    }

    private static JSONObject mapJson(RouteMap map) throws JSONException {
        if (map == null) throw new IllegalArgumentException("缺少线路图");
        JSONArray places = new JSONArray();
        for (RouteMap.Place place : map.places()) {
            places.put(new JSONObject().put("id", place.id()).put("name", place.name())
                    .put("x", place.x()).put("y", place.y()));
        }
        JSONArray links = new JSONArray();
        for (RouteMap.Link link : map.links()) {
            links.put(new JSONObject().put("id", link.id()).put("from", link.from()).put("to", link.to()));
        }
        JSONObject json = new JSONObject().put("id", map.id()).put("name", map.name())
                .put("places", places).put("links", links);
        if (!map.artworkId().isEmpty()) json.put("artworkId", map.artworkId());
        return json;
    }

    private static RouteMap readMap(JSONObject json) throws JSONException {
        JSONArray placeArray = array(json, "places");
        List<RouteMap.Place> places = new ArrayList<>(placeArray.length());
        for (int i = 0; i < placeArray.length(); i++) {
            JSONObject place = object(placeArray.get(i), "地点");
            places.add(new RouteMap.Place(string(place, "id"), string(place, "name"),
                    coordinate(place, "x"), coordinate(place, "y")));
        }
        JSONArray linkArray = array(json, "links");
        List<RouteMap.Link> links = new ArrayList<>(linkArray.length());
        for (int i = 0; i < linkArray.length(); i++) {
            JSONObject link = object(linkArray.get(i), "连接");
            links.add(new RouteMap.Link(string(link, "id"), string(link, "from"), string(link, "to")));
        }
        return new RouteMap(string(json, "id"), string(json, "name"), places, links,
                json.has("artworkId") ? string(json, "artworkId") : "");
    }

    private static JSONObject pathJson(RoutePath path) throws JSONException {
        if (path == null) throw new IllegalArgumentException("缺少线路");
        return new JSONObject().put("id", path.id()).put("name", path.name()).put("mapId", path.mapId())
                .put("placeIds", new JSONArray(path.placeIds())).put("linkIds", new JSONArray(path.linkIds()))
                .put("viaIds", new JSONArray(path.viaIds()));
    }

    private static RoutePath readPath(JSONObject json) throws JSONException {
        return new RoutePath(string(json, "id"), string(json, "name"), string(json, "mapId"),
                strings(array(json, "placeIds"), "placeIds"),
                strings(array(json, "linkIds"), "linkIds"), strings(array(json, "viaIds"), "viaIds"));
    }

    private static Object parse(String json) throws JSONException {
        if (json == null || json.trim().isEmpty()) throw new IllegalArgumentException("JSON 数据为空");
        JSONTokener tokener = new JSONTokener(json);
        Object value = tokener.nextValue();
        if (tokener.nextClean() != 0) throw new IllegalArgumentException("JSON 数据末尾包含多余内容");
        return value;
    }

    private static JSONObject object(Object value, String label) {
        if (!(value instanceof JSONObject)) throw new IllegalArgumentException(label + "必须是对象");
        return (JSONObject) value;
    }

    private static JSONArray array(JSONObject json, String key) throws JSONException {
        Object value = json.get(key);
        if (!(value instanceof JSONArray)) throw new IllegalArgumentException("字段 " + key + " 必须是数组");
        return (JSONArray) value;
    }

    private static String string(JSONObject json, String key) throws JSONException {
        Object value = json.get(key);
        if (!(value instanceof String)) throw new IllegalArgumentException("字段 " + key + " 必须是字符串");
        return (String) value;
    }

    private static List<String> strings(JSONArray values, String key) throws JSONException {
        List<String> result = new ArrayList<>(values.length());
        for (int i = 0; i < values.length(); i++) {
            Object value = values.get(i);
            if (!(value instanceof String)) {
                throw new IllegalArgumentException("字段 " + key + " 的第 " + (i + 1) + " 项必须是字符串");
            }
            result.add((String) value);
        }
        return result;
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

    private static float coordinate(JSONObject json, String key) throws JSONException {
        Object value = json.get(key);
        if (!(value instanceof Number)) throw new IllegalArgumentException("地点坐标必须是数字");
        float coordinate = ((Number) value).floatValue();
        if (!Float.isFinite(coordinate)) throw new IllegalArgumentException("地点坐标必须是有限数字");
        return coordinate;
    }

    private static void requireVersion(JSONObject root) throws JSONException {
        if (integer(root, "version") != VERSION) throw new IllegalArgumentException("不支持的线路数据版本");
    }

    private static IllegalArgumentException invalid(String message, Exception cause) {
        String detail = cause.getMessage();
        return new IllegalArgumentException(message + (detail == null ? "" : "：" + detail), cause);
    }
}
