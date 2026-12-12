import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Converts the AMap subway kernel's drawing data without running downloaded JavaScript. */
public final class ExtractBeijingSubway {
    private static final String MAP_ID = "builtin:amap:beijing";
    private static final String ARTWORK_ID = "beijing-reference-20261212";
    private static final String PAGE = "https://www.amap.com/ssr/subway/beijing-1100#city=1100";
    private static final String DATA = "https://webapi.amap.com/subway/data/1100_drw_beijing.json";

    private record Point(float x, float y) {
        static Point parse(String value) {
            String[] parts = value.trim().split("\\s+");
            if (parts.length != 2) throw new IllegalArgumentException("Invalid point: " + value);
            Point result = new Point(Float.parseFloat(parts[0]), Float.parseFloat(parts[1]));
            if (!Float.isFinite(result.x) || !Float.isFinite(result.y)) {
                throw new IllegalArgumentException("Non-finite point: " + value);
            }
            return result;
        }

        JSONArray json() { return new JSONArray().put(x).put(y); }
    }

    private static final class Segment {
        final String id;
        final String from;
        final String to;
        final JSONArray paths = new JSONArray();

        Segment(String from, String to) {
            this.from = from;
            this.to = to;
            id = "amap:beijing:link:" + (from.compareTo(to) < 0 ? from + ":" + to : to + ":" + from);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 5) {
            throw new IllegalArgumentException("Usage: ExtractBeijingSubway <source.json> <transfer-station.png> <reference-layout.json> <output-directory> <capture-date>");
        }
        Path source = Path.of(args[0]);
        Path icon = Path.of(args[1]);
        Path layoutFile = Path.of(args[2]);
        Path output = Path.of(args[3]);
        byte[] layoutBytes = Files.readAllBytes(layoutFile);
        JSONObject referenceLayout = new JSONObject(new String(layoutBytes, StandardCharsets.UTF_8));
        byte[] referenceBytes = Files.readAllBytes(layoutFile.resolveSibling("reference-map.jpg"));
        byte[] sourceBytes = Files.readAllBytes(source);
        byte[] iconBytes = Files.readAllBytes(icon);
        JSONObject data = new JSONObject(new String(sourceBytes, StandardCharsets.UTF_8));
        if (!"1100".equals(data.getString("i"))) throw new IllegalArgumentException("Not Beijing data");
        if (iconBytes.length < 8 || iconBytes[0] != (byte) 137 || iconBytes[1] != 80
                || iconBytes[2] != 78 || iconBytes[3] != 71) throw new IllegalArgumentException("Not a PNG");

        Map<String, JSONObject> lines = new LinkedHashMap<>();
        Map<String, JSONObject> stations = new LinkedHashMap<>();
        for (Object value : data.getJSONArray("l")) {
            JSONObject line = (JSONObject) value;
            if (!"1".equals(line.getString("su"))) continue;
            if (!line.getString("cl").matches("[0-9a-fA-F]{6}")) {
                throw new IllegalArgumentException("Invalid line color");
            }
            lines.put(line.getString("ls"), line);
            for (Object stationValue : line.getJSONArray("st")) {
                JSONObject station = (JSONObject) stationValue;
                if ("1".equals(station.getString("su"))) {
                    // The original kernel overwrites each shared si while retaining insertion order.
                    stations.put(station.getString("si"), station);
                }
            }
        }

        JSONArray places = new JSONArray();
        JSONArray artworkStations = new JSONArray();
        Map<String, Point> stationPoints = new LinkedHashMap<>();
        for (Map.Entry<String, JSONObject> entry : stations.entrySet()) {
            JSONObject station = entry.getValue();
            Point point = Point.parse(station.getString("p"));
            stationPoints.put(entry.getKey(), point);
            String id = placeId(entry.getKey());
            places.put(new JSONObject().put("id", id).put("name", station.getString("n"))
                    .put("x", point.x).put("y", point.y));
            String color = null;
            for (String lineId : station.getString("r").split("\\|")) {
                if (lines.containsKey(lineId)) {
                    color = "#" + lines.get(lineId).getString("cl");
                    break;
                }
            }
            if (color == null) throw new IllegalArgumentException("Station has no active line: " + id);
            artworkStations.put(new JSONObject().put("id", id).put("name", station.getString("n"))
                    .put("x", point.x).put("y", point.y).put("color", color)
                    .put("labelDirection", Integer.parseInt(station.getString("lg")))
                    .put("transfer", !"0".equals(station.getString("t"))));
        }

        Map<String, Segment> segments = new LinkedHashMap<>();
        JSONArray artworkLines = new JSONArray();
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        for (Map.Entry<String, JSONObject> entry : lines.entrySet()) {
            String lineId = entry.getKey();
            JSONObject line = entry.getValue();
            List<Point> points = new ArrayList<>();
            for (Object value : line.getJSONArray("c")) {
                Point p = Point.parse((String) value);
                points.add(p);
                minX = Math.min(minX, p.x); minY = Math.min(minY, p.y);
                maxX = Math.max(maxX, p.x); maxY = Math.max(maxY, p.y);
            }
            Map<Point, String> anchors = new LinkedHashMap<>();
            for (Object value : line.getJSONArray("st")) {
                JSONObject station = (JSONObject) value;
                if (!"1".equals(station.getString("su"))) continue;
                String[] routeIds = station.getString("r").split("\\|");
                String[] positions = station.getString("rs").split("\\|");
                Point anchor = null;
                for (int i = 0; i < routeIds.length; i++) {
                    if (lineId.equals(routeIds[i])) {
                        if (i >= positions.length) throw new IllegalArgumentException("Missing station anchor");
                        anchor = Point.parse(positions[i]);
                        break;
                    }
                }
                if (anchor == null || !points.contains(anchor)) {
                    throw new IllegalArgumentException("Station is not on its source path: " + line.getString("ln") + " / " + station.getString("n"));
                }
                String previous = anchors.put(anchor, station.getString("si"));
                if (previous != null && !previous.equals(station.getString("si"))) {
                    throw new IllegalArgumentException("Different stations share a line anchor");
                }
            }

            String previousStation = null;
            List<Point> pending = new ArrayList<>();
            Map<String, Boolean> visited = new LinkedHashMap<>();
            for (Point p : points) {
                if (previousStation != null && (pending.isEmpty() || !pending.get(pending.size() - 1).equals(p))) {
                    pending.add(p);
                }
                String stationId = anchors.get(p);
                if (stationId == null) continue;
                visited.put(stationId, true);
                if (previousStation != null && !previousStation.equals(stationId)) {
                    String key = previousStation.compareTo(stationId) < 0
                            ? previousStation + ":" + stationId : stationId + ":" + previousStation;
                    Segment segment = segments.get(key);
                    if (segment == null) {
                        segment = new Segment(previousStation, stationId);
                        segments.put(key, segment);
                    }
                    List<Point> path = new ArrayList<>(pending);
                    if (!segment.from.equals(previousStation)) Collections.reverse(path);
                    JSONObject visual = new JSONObject().put("color", "#" + line.getString("cl"))
                            .put("points", pointArray(path));
                    boolean duplicate = false;
                    for (Object existing : segment.paths) {
                        if (((JSONObject) existing).similar(visual)) { duplicate = true; break; }
                    }
                    if (!duplicate) segment.paths.put(visual);
                }
                previousStation = stationId;
                pending.clear();
                pending.add(p);
            }
            if (visited.size() != anchors.size()) throw new IllegalArgumentException("Unvisited station anchors");

            JSONArray labels = new JSONArray();
            for (Object value : line.getJSONArray("lp")) {
                Point label = Point.parse((String) value);
                float width = Math.min(line.getString("ln").length(), 6) * 12 + 6;
                Point center = new Point(label.x + width / 2, label.y - 5);
                Point nearest = null;
                double distance = Double.POSITIVE_INFINITY;
                // Match the SSR page's line-name MutationObserver in the colorful theme.
                for (JSONObject station : stations.values()) {
                    if (!lineId.equals(station.getString("r").split("\\|")[0])) continue;
                    Point candidate = Point.parse(station.getString("p"));
                    double d = distanceSquared(center, candidate);
                    if (d < distance) { distance = d; nearest = candidate; }
                }
                if (nearest == null) {
                    for (JSONObject candidateLine : lines.values()) {
                        if (!line.getString("cl").equals(candidateLine.getString("cl"))) continue;
                        JSONArray raw = candidateLine.getJSONArray("c");
                        for (int i : new int[]{0, raw.length() - 1}) {
                            Point candidate = Point.parse(raw.getString(i));
                            double d = distanceSquared(center, candidate);
                            if (d < distance) { distance = d; nearest = candidate; }
                        }
                    }
                }
                if (nearest != null && distance > 26 * 26) {
                    float ratio = (float) (26 / Math.sqrt(distance));
                    label = new Point(nearest.x + (center.x - nearest.x) * ratio - width / 2,
                            nearest.y + (center.y - nearest.y) * ratio + 5);
                }
                labels.put(label.json());
            }
            artworkLines.put(new JSONObject().put("id", lineId).put("name", line.getString("ln"))
                    .put("color", "#" + line.getString("cl"))
                    .put("points", pointArray(points)).put("labels", labels));
        }

        JSONArray links = new JSONArray();
        JSONArray artworkLinks = new JSONArray();
        for (Segment segment : segments.values()) {
            links.put(new JSONObject().put("id", segment.id).put("from", placeId(segment.from))
                    .put("to", placeId(segment.to)));
            artworkLinks.put(new JSONObject().put("id", segment.id).put("paths", segment.paths));
        }
        JSONArray bounds = new JSONArray().put(minX - 130).put(minY - 70).put(maxX + 130).put(maxY + 70);
        JSONObject map = new JSONObject().put("id", MAP_ID).put("name", "北京地铁")
                .put("artworkId", ARTWORK_ID).put("places", places).put("links", links);
        JSONObject artwork = new JSONObject().put("bounds", bounds).put("lines", artworkLines)
                .put("stations", artworkStations).put("links", artworkLinks);
        applyReferenceLayout(map, artwork, referenceLayout);
        JSONObject metadata = new JSONObject().put("sourcePage", PAGE).put("sourceData", DATA)
                .put("sourceRenderer", "https://m.amap.com/subway/subwayapi.js")
                .put("sourceTheme", "user-reference").put("capturedOn", args[4])
                .put("reference", "用户提供的北京轨道交通线网图；站点坐标和区间路径按参考图校准")
                .put("referenceSha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(referenceBytes)))
                .put("layoutSha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(layoutBytes)))
                .put("sourceSha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(sourceBytes)))
                .put("artworkId", ARTWORK_ID).put("lineCount", lines.size()).put("stationCount", stations.size())
                .put("linkCount", segments.size()).put("attribution", "底图：用户提供的北京轨道交通线网图；连接数据：高德地图")
                .put("notes", "选路保留来源 su=1 的站点及连接身份；站点、站名和区间高亮位置使用参考图坐标。两份大红门身份保留并对应参考图同一个物理站点，点选时区分相邻站序。无向最少连接段选路用于辅助提醒，实际运营及换乘开放情况以现场为准。");
        Files.createDirectories(output);
        write(output.resolve("route-map.json"), map.toString());
        write(output.resolve("artwork.json"), artwork.toString());
        write(output.resolve("source.json"), new String(sourceBytes, StandardCharsets.UTF_8));
        write(output.resolve("source-metadata.json"), metadata.toString(2) + "\n");
        write(output.resolve("beijing.svg"), svg(artwork, iconBytes, referenceBytes));
        Files.write(output.resolve("reference-layout.json"), layoutBytes);
        Files.write(output.resolve("reference-map.jpg"), referenceBytes);
        Files.write(output.resolve("transfer-station.png"), iconBytes);
        System.out.printf("Extracted %d lines, %d stations, %d links into %s%n", lines.size(), stations.size(), segments.size(), output);
    }

    private static void applyReferenceLayout(JSONObject map, JSONObject artwork, JSONObject layout) {
        Map<String, JSONObject> stations = index(layout.getJSONArray("stations"));
        Map<String, JSONObject> lines = index(layout.getJSONArray("lines"));
        Map<String, JSONObject> links = index(layout.getJSONArray("links"));
        if (stations.size() != map.getJSONArray("places").length()
                || lines.size() != artwork.getJSONArray("lines").length()
                || links.size() != map.getJSONArray("links").length()) {
            throw new IllegalArgumentException("Reference layout does not cover the complete source graph");
        }
        Map<String, String> stationColors = new LinkedHashMap<>();
        for (Object value : map.getJSONArray("links")) {
            JSONObject link = (JSONObject) value;
            JSONObject visual = required(links, link.getString("id"));
            String color = visual.getJSONArray("paths").getJSONObject(0).getString("color");
            stationColors.putIfAbsent(link.getString("from"), color);
            stationColors.putIfAbsent(link.getString("to"), color);
        }
        for (Object value : map.getJSONArray("places")) {
            JSONObject place = (JSONObject) value;
            JSONObject position = required(stations, place.getString("id"));
            place.put("x", coordinate(position, "x")).put("y", coordinate(position, "y"));
        }
        for (Object value : artwork.getJSONArray("stations")) {
            JSONObject station = (JSONObject) value;
            JSONObject position = required(stations, station.getString("id"));
            station.put("x", coordinate(position, "x")).put("y", coordinate(position, "y"))
                    .put("labelX", coordinate(position, "labelX"))
                    .put("labelY", coordinate(position, "labelY"))
                    .put("labelAlign", position.getString("labelAlign"))
                    .put("radius", coordinate(position, "radius"))
                    .put("color", stationColors.get(station.getString("id")));
            if (position.has("labelBounds")) station.put("labelBounds", position.getJSONArray("labelBounds"));
        }
        for (Object value : artwork.getJSONArray("lines")) {
            JSONObject line = (JSONObject) value;
            JSONObject visual = required(lines, line.getString("id"));
            line.put("points", visual.getJSONArray("points")).put("labels", visual.getJSONArray("labels"))
                    .put("color", visual.getString("color"));
        }
        for (Object value : artwork.getJSONArray("links")) {
            JSONObject link = (JSONObject) value;
            link.put("paths", required(links, link.getString("id")).getJSONArray("paths"));
        }
        JSONObject reference = layout.getJSONObject("reference");
        artwork.put("bounds", layout.getJSONArray("bounds"))
                .put("background", new JSONObject().put("asset", reference.getString("asset"))
                        .put("width", reference.getInt("width")).put("height", reference.getInt("height")));
    }

    private static Map<String, JSONObject> index(JSONArray values) {
        Map<String, JSONObject> result = new LinkedHashMap<>();
        for (Object value : values) {
            JSONObject record = (JSONObject) value;
            if (result.put(record.getString("id"), record) != null) {
                throw new IllegalArgumentException("Duplicate reference identity");
            }
        }
        return result;
    }

    private static JSONObject required(Map<String, JSONObject> records, String id) {
        JSONObject value = records.get(id);
        if (value == null) throw new IllegalArgumentException("Missing reference identity: " + id);
        return value;
    }

    private static float coordinate(JSONObject record, String key) {
        float value = record.getFloat(key);
        if (!Float.isFinite(value)) throw new IllegalArgumentException("Non-finite reference coordinate");
        return value;
    }

    private static String placeId(String id) { return "amap:beijing:station:" + id; }
    private static double distanceSquared(Point a, Point b) { return Math.pow(a.x - b.x, 2) + Math.pow(a.y - b.y, 2); }
    private static JSONArray pointArray(List<Point> points) {
        JSONArray result = new JSONArray();
        for (Point point : points) result.put(point.json());
        return result;
    }
    private static void write(Path path, String content) throws IOException { Files.writeString(path, content, StandardCharsets.UTF_8); }
    private static String xml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    private static String svg(JSONObject artwork, byte[] icon, byte[] reference) {
        JSONArray b = artwork.getJSONArray("bounds");
        StringBuilder s = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        s.append("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\" viewBox=\"")
                .append(b.getFloat(0)).append(' ').append(b.getFloat(1)).append(' ')
                .append(b.getFloat(2) - b.getFloat(0)).append(' ').append(b.getFloat(3) - b.getFloat(1))
                .append("\" width=\"1600\" height=\"1070\" font-family=\"Microsoft YaHei,Arial,Verdana,Helvetica,sans-serif\">\n")
                .append("<title>北京地铁 · 参考图校准</title><desc>用户提供的北京轨道交通线网图；连接数据来源：")
                .append(xml(PAGE)).append("</desc>\n");
        if (artwork.has("background")) {
            return s.append("<g id=\"drag_handle\"><image width=\"")
                    .append(artwork.getJSONObject("background").getInt("width")).append("\" height=\"")
                    .append(artwork.getJSONObject("background").getInt("height"))
                    .append("\" xlink:href=\"data:image/jpeg;base64,")
                    .append(Base64.getEncoder().encodeToString(reference)).append("\"/></g></svg>\n").toString();
        }
        s.append("<defs><image id=\"transferStation\" width=\"26\" height=\"26\" xlink:href=\"data:image/png;base64,")
                .append(Base64.getEncoder().encodeToString(icon)).append("\"/></defs>\n")
                .append("<g id=\"drag_handle\"><g id=\"svg-g\"><g id=\"g-line-normal\" fill=\"none\" stroke-width=\"6\">\n");
        for (Object value : artwork.getJSONArray("lines")) {
            JSONObject line = (JSONObject) value;
            s.append("<path id=\"line-").append(xml(line.getString("id"))).append("\" stroke=\"")
                    .append(line.getString("color")).append("\" d=\"");
            JSONArray points = line.getJSONArray("points");
            for (int i = 0; i < points.length(); i++) {
                JSONArray p = points.getJSONArray(i);
                s.append(i == 0 ? 'M' : 'L').append(p.getFloat(0)).append(' ').append(p.getFloat(1));
            }
            s.append("\"/>\n");
        }
        s.append("</g><g id=\"g-station-normal\">\n");
        for (Object value : artwork.getJSONArray("stations")) {
            JSONObject station = (JSONObject) value;
            float x = station.getFloat("x"), y = station.getFloat("y");
            if (station.getBoolean("transfer")) {
                s.append("<use xlink:href=\"#transferStation\" x=\"").append(x - 13).append("\" y=\"").append(y - 13).append("\"/>\n");
            } else {
                s.append("<circle cx=\"").append(x).append("\" cy=\"").append(y)
                        .append("\" r=\"5\" fill=\"white\" stroke=\"").append(station.getString("color"))
                        .append("\" stroke-width=\"2\"/>\n");
            }
        }
        s.append("</g><g id=\"g-st-na-normal\" font-size=\"12\" font-weight=\"600\">\n");
        for (Object value : artwork.getJSONArray("stations")) {
            JSONObject station = (JSONObject) value;
            int d = station.getInt("labelDirection");
            float x = station.getFloat("x"), y = station.getFloat("y");
            String anchor = d == 0 || d == 4 ? "middle" : d >= 1 && d <= 3 ? "start" : "end";
            if (d >= 1 && d <= 3) x += 14;
            if (d >= 5 && d <= 7) x -= 14;
            y += d == 2 || d == 6 ? 1 : d == 0 || d == 1 || d == 7 ? -22 : 20;
            s.append("<text x=\"").append(x).append("\" y=\"").append(y).append("\" text-anchor=\"")
                    .append(anchor).append("\">").append(xml(station.getString("name"))).append("</text>\n");
        }
        s.append("</g><g id=\"g-line-name\">\n");
        for (Object value : artwork.getJSONArray("lines")) {
            JSONObject line = (JSONObject) value;
            int width = Math.min(line.getString("name").length(), 6) * 12 + 6;
            for (Object label : line.getJSONArray("labels")) {
                JSONArray p = (JSONArray) label;
                s.append("<g transform=\"translate(").append(p.getFloat(0)).append(' ').append(p.getFloat(1) - 15)
                        .append(")\"><rect width=\"").append(width).append("\" height=\"20\" rx=\"3\" fill=\"")
                        .append(line.getString("color")).append("\"/><text x=\"").append(width / 2f)
                        .append("\" y=\"14\" font-size=\"12\" fill=\"white\" text-anchor=\"middle\">")
                        .append(xml(line.getString("name"))).append("</text></g>\n");
            }
        }
        return s.append("</g></g></g></svg>\n").toString();
    }
}
