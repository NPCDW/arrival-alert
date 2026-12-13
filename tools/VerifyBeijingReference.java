import org.json.JSONArray;
import org.json.JSONObject;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.imageio.ImageIO;

/** Checks retained route geometry against the actual offline reference pixels. */
public final class VerifyBeijingReference {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Usage: VerifyBeijingReference <asset-directory>");
        Path assets = Path.of(args[0]);
        JSONObject artwork = new JSONObject(Files.readString(assets.resolve("artwork.json")));
        JSONObject map = new JSONObject(Files.readString(assets.resolve("route-map.json")));
        BufferedImage image = ImageIO.read(assets.resolve("reference-map.jpg").toFile());
        if (image == null || image.getWidth() != 3200 || image.getHeight() != 2140) {
            throw new IllegalArgumentException("Invalid reference image dimensions");
        }
        Map<String, JSONObject> stations = index(map.getJSONArray("places"));
        Map<String, JSONObject> visuals = index(artwork.getJSONArray("links"));
        int checked = 0;
        for (Object value : map.getJSONArray("links")) {
            JSONObject link = (JSONObject) value;
            JSONObject from = stations.get(link.getString("from"));
            JSONObject to = stations.get(link.getString("to"));
            for (Object visual : visuals.get(link.getString("id")).getJSONArray("paths")) {
                JSONObject path = (JSONObject) visual;
                int color = Integer.parseInt(path.getString("color").substring(1), 16);
                JSONArray points = path.getJSONArray("points");
                int sampled = 0, matched = 0;
                for (int i = 1; i < points.length(); i++) {
                    JSONArray a = points.getJSONArray(i - 1), b = points.getJSONArray(i);
                    double dx = b.getDouble(0) - a.getDouble(0), dy = b.getDouble(1) - a.getDouble(1);
                    int steps = Math.max(1, (int) Math.ceil(Math.hypot(dx, dy) / 2));
                    for (int step = 0; step < steps; step++) {
                        double x = a.getDouble(0) + dx * step / steps;
                        double y = a.getDouble(1) + dy * step / steps;
                        // Station symbols cover the paint at segment endpoints.
                        if (Math.hypot(x - from.getDouble("x"), y - from.getDouble("y")) < 18
                                || Math.hypot(x - to.getDouble("x"), y - to.getDouble("y")) < 18) continue;
                        sampled++;
                        if (nearColor(image, (int) Math.round(x), (int) Math.round(y), color)) matched++;
                    }
                }
                if (sampled < 5) continue;
                checked++;
                if (matched < sampled * .75) {
                    throw new IllegalStateException(from.getString("name") + " → " + to.getString("name")
                            + " leaves the reference track: " + matched + "/" + sampled);
                }
            }
        }
        if (checked <= 250) throw new IllegalStateException("Too few reference tracks checked: " + checked);
        System.out.println("Verified " + checked + " retained paths against reference track pixels");
        verifyRouteCenters(image, artwork, map, stations, visuals);
        verifyCalibrationResources(assets, image, artwork, map, stations, visuals);
    }

    private record Track(String lineId, String linkSuffix) {}

    private static void verifyRouteCenters(BufferedImage image, JSONObject artwork, JSONObject map,
            Map<String, JSONObject> stations, Map<String, JSONObject> visuals) {
        String line13 = "110100033066";
        Track[] routeLinks = {
                new Track(line13, "110100033066013:110100033066014"), // 五道口 → 上地
                new Track(line13, "110100023118014:110100033066013"), // 上地 → 清河站
                new Track(line13, "110100023118008:110100023118014"), // 清河站 → 西二旗
                new Track(line13, "110100023118008:110100033066011"), // 西二旗 → 龙泽
                new Track(line13, "110100033066010:110100033066011"), // 龙泽 → 回龙观
                new Track(line13, "110100023114015:110100033066010"), // 回龙观 → 霍营
                new Track(line13, "110100023100020:110100023114015"), // 霍营 → 立水桥
                new Track(line13, "110100023100020:110100033066007"), // 立水桥 → 北苑
                new Track(line13, "110100023070002:110100033066007"), // 北苑 → 望京西
                new Track("900000099933", "110100023070002:110100023282014"), // 望京西 → 太阳宫
                new Track("110100023282", "110100023096003:110100023282014"), // 太阳宫 → 三元桥
                new Track("110100023096", "110100023096001:110100023096003")  // 三元桥 → 3号航站楼
        };
        Map<String, JSONObject> links = index(map.getJSONArray("links"));
        Map<String, JSONObject> lines = index(artwork.getJSONArray("lines"));
        int total = 0;
        for (Track track : routeLinks) {
            String id = "amap:beijing:link:" + track.linkSuffix();
            JSONObject line = lines.get(track.lineId());
            String color = line.getString("color");
            int rgb = Integer.parseInt(color.substring(1), 16);
            JSONObject link = links.get(id);
            JSONObject from = stations.get(link.getString("from"));
            JSONObject to = stations.get(link.getString("to"));
            JSONArray points = null;
            for (Object value : visuals.get(id).getJSONArray("paths")) {
                JSONObject path = (JSONObject) value;
                if (color.equals(path.getString("color"))) {
                    if (points != null) throw new IllegalStateException("Duplicate path: " + id);
                    points = path.getJSONArray("points");
                }
            }
            if (points == null) throw new IllegalStateException("Missing path: " + id);
            int sampled = 0, eligible = 0;
            double maxError = 0, squaredError = 0;
            for (int i = 1; i < points.length(); i++) {
                JSONArray a = points.getJSONArray(i - 1), b = points.getJSONArray(i);
                double dx = b.getDouble(0) - a.getDouble(0), dy = b.getDouble(1) - a.getDouble(1);
                double length = Math.hypot(dx, dy);
                if (length == 0) throw new IllegalStateException("Repeated centerline point: " + id);
                int steps = Math.max(1, (int) Math.ceil(length * 2));
                for (int step = 0; step < steps; step++) {
                    double x = a.getDouble(0) + dx * (step + .5) / steps;
                    double y = a.getDouble(1) + dy * (step + .5) / steps;
                    // A transfer symbol can be centered between two tracks.
                    if (stationDistance(from, x, y) < 20 || stationDistance(to, x, y) < 20) continue;
                    eligible++;
                    double error = centerError(image, x, y, -dy / length, dx / length, rgb);
                    // The airport track passes under Line 14 and widens at the terminal forks.
                    if (Double.isNaN(error) && track.lineId().equals("110100023096")) continue;
                    if (Double.isNaN(error)) throw new IllegalStateException("Incomplete track at " + x + "," + y);
                    if (error > .75) {
                        throw new IllegalStateException(from.getString("name") + " → " + to.getString("name")
                                + " is off the track center by " + error + " px at " + x + "," + y);
                    }
                    sampled++;
                    maxError = Math.max(maxError, error);
                    squaredError += error * error;
                }
            }
            if (sampled < 10 || sampled < eligible * .8) throw new IllegalStateException("Too few center samples: " + id);
            total += sampled;
            System.out.printf("Centered %s → %s: %d samples, max %.3f px, RMS %.3f px%n",
                    from.getString("name"), to.getString("name"), sampled,
                    maxError, Math.sqrt(squaredError / sampled));
        }
        if (total < 2900) throw new IllegalStateException("Too few track center samples: " + total);
        System.out.println("Verified " + total + " center samples with a 0.75 px maximum error");
    }

    private static double centerError(BufferedImage image, double x, double y, double nx, double ny, int color) {
        double first = Double.NaN, last = Double.NaN;
        int hits = 0;
        // Interpolate actual JPEG pixels along the path normal, rather than accepting any
        // matching pixel in a ±3 px square. An 11 px stripe can otherwise hide a 2 px offset.
        for (int i = -180; i <= 180; i++) {
            double offset = i * .05;
            // Canvas maps the bitmap edges to the artwork bounds. Pixel centers are at i + 0.5.
            if (matchesColor(image, x + nx * offset - .5, y + ny * offset - .5, color)) {
                if (hits == 0) first = offset;
                last = offset;
                hits++;
            }
        }
        double width = last - first + .05;
        if (hits == 0 || width < 10 || width > 12 || hits * .05 < width - .1) return Double.NaN;
        return Math.abs((first + last) / 2);
    }

    private static boolean matchesColor(BufferedImage image, double x, double y, int color) {
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y);
        if (ix < 0 || iy < 0 || ix + 1 >= image.getWidth() || iy + 1 >= image.getHeight()) return false;
        double fx = x - ix, fy = y - iy, distance = 0;
        for (int channel = 0; channel < 3; channel++) {
            int shift = 16 - channel * 8;
            double top = (image.getRGB(ix, iy) >> shift & 255) * (1 - fx)
                    + (image.getRGB(ix + 1, iy) >> shift & 255) * fx;
            double bottom = (image.getRGB(ix, iy + 1) >> shift & 255) * (1 - fx)
                    + (image.getRGB(ix + 1, iy + 1) >> shift & 255) * fx;
            double error = top * (1 - fy) + bottom * fy - (color >> shift & 255);
            distance += error * error;
        }
        return distance < 55 * 55;
    }

    private static boolean containsPath(JSONArray line, JSONArray path) {
        for (int start = 0; start <= line.length() - path.length(); start++) {
            boolean forward = true, reverse = true;
            for (int i = 0; i < path.length(); i++) {
                forward &= line.getJSONArray(start + i).similar(path.getJSONArray(i));
                reverse &= line.getJSONArray(start + i).similar(path.getJSONArray(path.length() - 1 - i));
            }
            if (forward || reverse) return true;
        }
        return false;
    }

    private static double stationDistance(JSONObject station, double x, double y) {
        return Math.hypot(x - station.getDouble("x"), y - station.getDouble("y"));
    }

    private static void verifyCalibrationResources(Path assets, BufferedImage image, JSONObject artwork, JSONObject map,
            Map<String, JSONObject> stations, Map<String, JSONObject> visuals) throws Exception {
        JSONObject layout = new JSONObject(Files.readString(assets.resolve("reference-layout.json")));
        JSONObject metadata = new JSONObject(Files.readString(assets.resolve("source-metadata.json")));
        for (String name : new String[] {"source", "reference", "layout"}) {
            String file = name.equals("reference") ? "reference-map.jpg"
                    : name.equals("layout") ? "reference-layout.json" : "source.json";
            String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(Files.readAllBytes(assets.resolve(file))));
            if (!digest.equals(metadata.getString(name + "Sha256"))) {
                throw new IllegalStateException("Stale " + name + " digest");
            }
        }
        Map<String, JSONObject> layoutLinks = index(layout.getJSONArray("links"));
        Map<String, JSONObject> artworkStations = index(artwork.getJSONArray("stations"));
        Map<String, JSONObject> layoutLines = index(layout.getJSONArray("lines"));
        if (stations.size() != 411 || visuals.size() != 499 || layoutLinks.size() != visuals.size()
                || layoutLines.size() != 27 || map.getJSONArray("links").length() != visuals.size()) {
            throw new IllegalStateException("Incomplete canonical Beijing graph or layout");
        }
        for (Object value : map.getJSONArray("links")) {
            JSONObject link = (JSONObject) value;
            String id = link.getString("id");
            JSONArray paths = visuals.get(id).getJSONArray("paths");
            if (!paths.similar(layoutLinks.get(id).getJSONArray("paths"))) {
                throw new IllegalStateException("Artwork/layout paths differ: " + id);
            }
            for (Object item : paths) {
                JSONObject path = (JSONObject) item;
                JSONArray points = path.getJSONArray("points");
                if (points.length() < 2
                        || stationDistance(stations.get(link.getString("from")), points.getJSONArray(0).getDouble(0),
                                points.getJSONArray(0).getDouble(1))
                                > (artworkStations.get(link.getString("from")).getBoolean("transfer") ? 16 : .001)
                        || stationDistance(stations.get(link.getString("to")),
                                points.getJSONArray(points.length() - 1).getDouble(0),
                                points.getJSONArray(points.length() - 1).getDouble(1))
                                > (artworkStations.get(link.getString("to")).getBoolean("transfer") ? 16 : .001)) {
                    throw new IllegalStateException("Path lost its canonical endpoints: " + id);
                }
                if (layoutLines.values().stream().noneMatch(line ->
                        line.getString("color").equals(path.getString("color"))
                                && containsPath(line.getJSONArray("points"), points))) {
                    throw new IllegalStateException("Whole-line geometry differs from its route edge: " + id);
                }
            }
        }
        for (Object value : artwork.getJSONArray("lines")) {
            JSONObject line = (JSONObject) value;
            if (!line.getJSONArray("points").similar(layoutLines.get(line.getString("id")).getJSONArray("points"))) {
                throw new IllegalStateException("Artwork/layout whole-line points differ: " + line.getString("id"));
            }
        }
        JSONArray cleared = layout.getJSONObject("reference").getJSONArray("clearRegions");
        // The first region holds the restored legend; the other corners stay empty.
        for (int i = 1; i < cleared.length(); i++) {
            JSONArray region = cleared.getJSONArray(i);
            for (int y = region.getInt(1); y < region.getInt(3); y++) {
                for (int x = region.getInt(0); x < region.getInt(2); x++) {
                    int pixel = image.getRGB(x, y);
                    if ((pixel >> 16 & 255) < 250 || (pixel >> 8 & 255) < 250 || (pixel & 255) < 250) {
                        throw new IllegalStateException("Unexpected corner content at " + x + "," + y);
                    }
                }
            }
        }
        System.out.println("Verified all 499 canonical links, 27 line geometries, three metadata digests and cleared corners");
    }

    private static Map<String, JSONObject> index(JSONArray values) {
        Map<String, JSONObject> result = new LinkedHashMap<>();
        for (Object value : values) {
            JSONObject record = (JSONObject) value;
            result.put(record.getString("id"), record);
        }
        return result;
    }

    private static boolean nearColor(BufferedImage image, int x, int y, int color) {
        for (int dy = -3; dy <= 3; dy++) {
            for (int dx = -3; dx <= 3; dx++) {
                int px = x + dx, py = y + dy;
                if (px < 0 || py < 0 || px >= image.getWidth() || py >= image.getHeight()) continue;
                int actual = image.getRGB(px, py);
                int red = (actual >> 16 & 255) - (color >> 16 & 255);
                int green = (actual >> 8 & 255) - (color >> 8 & 255);
                int blue = (actual & 255) - (color & 255);
                if (red * red + green * green + blue * blue < 65 * 65) return true;
            }
        }
        return false;
    }
}
