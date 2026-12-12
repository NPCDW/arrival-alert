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
        verifyLine13Centers(image, artwork, map, stations, visuals);
        verifyCalibrationResources(assets, image, artwork, map, stations, visuals);
    }

    private static void verifyLine13Centers(BufferedImage image, JSONObject artwork, JSONObject map,
            Map<String, JSONObject> stations, Map<String, JSONObject> visuals) {
        String[] routeLinks = {
                "110100033066013:110100033066014", // 五道口 → 上地
                "110100023118014:110100033066013", // 上地 → 清河站
                "110100023118008:110100023118014", // 清河站 → 西二旗
                "110100023118008:110100033066011", // 西二旗 → 龙泽
                "110100033066010:110100033066011", // 龙泽 → 回龙观
                "110100023114015:110100033066010"  // 回龙观 → 霍营
        };
        Map<String, JSONObject> links = index(map.getJSONArray("links"));
        JSONArray line = index(artwork.getJSONArray("lines")).get("110100033066").getJSONArray("points");
        int total = 0;
        for (String suffix : routeLinks) {
            String id = "amap:beijing:link:" + suffix;
            JSONObject link = links.get(id);
            JSONObject from = stations.get(link.getString("from"));
            JSONObject to = stations.get(link.getString("to"));
            JSONArray points = null;
            for (Object value : visuals.get(id).getJSONArray("paths")) {
                JSONObject path = (JSONObject) value;
                if ("#FFD727".equals(path.getString("color"))) {
                    if (points != null) throw new IllegalStateException("Duplicate 13号线 path: " + id);
                    points = path.getJSONArray("points");
                }
            }
            if (points == null) throw new IllegalStateException("Missing 13号线 path: " + id);
            int sampled = 0;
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
                    // Canonical transfer centers sit between the colored tracks. Only the
                    // symbol-covered connectors may leave the actual yellow centerline.
                    if (stationDistance(from, x, y) < 20 || stationDistance(to, x, y) < 20) continue;
                    double error = centerError(image, x, y, -dy / length, dx / length);
                    if (error > .75) {
                        throw new IllegalStateException(from.getString("name") + " → " + to.getString("name")
                                + " is off the yellow track center by " + error + " px at " + x + "," + y);
                    }
                    sampled++;
                    maxError = Math.max(maxError, error);
                    squaredError += error * error;
                }
            }
            if (sampled < 10) throw new IllegalStateException("Too few center samples: " + id);
            if (stationDistance(from, points.getJSONArray(0).getDouble(0), points.getJSONArray(0).getDouble(1)) > .001
                    || stationDistance(to, points.getJSONArray(points.length() - 1).getDouble(0),
                            points.getJSONArray(points.length() - 1).getDouble(1)) > .001) {
                throw new IllegalStateException("13号线 path lost its canonical endpoints: " + id);
            }
            if (!containsPath(line, points)) {
                throw new IllegalStateException("13号线 whole-line geometry differs from its route edge: " + id);
            }
            total += sampled;
            System.out.printf("Centered %s → %s: %d samples, max %.3f px, RMS %.3f px%n",
                    from.getString("name"), to.getString("name"), sampled,
                    maxError, Math.sqrt(squaredError / sampled));
        }
        if (total < 500) throw new IllegalStateException("Too few 13号线 center samples: " + total);
        System.out.println("Verified " + total + " 13号线 center samples with a 0.75 px maximum error");
    }

    private static double centerError(BufferedImage image, double x, double y, double nx, double ny) {
        double first = Double.NaN, last = Double.NaN;
        int hits = 0;
        // Interpolate actual JPEG pixels along the path normal, rather than accepting any
        // matching pixel in a ±3 px square. An 11 px stripe can otherwise hide a 2 px offset.
        for (int i = -180; i <= 180; i++) {
            double offset = i * .05;
            if (isYellow(image, x + nx * offset, y + ny * offset)) {
                if (hits == 0) first = offset;
                last = offset;
                hits++;
            }
        }
        double width = last - first + .05;
        if (hits == 0 || width < 8 || width > 13 || hits * .05 < width - .1) {
            throw new IllegalStateException("Missing complete yellow cross-section at " + x + "," + y);
        }
        return Math.abs((first + last) / 2);
    }

    private static boolean isYellow(BufferedImage image, double x, double y) {
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y);
        if (ix < 0 || iy < 0 || ix + 1 >= image.getWidth() || iy + 1 >= image.getHeight()) return false;
        double fx = x - ix, fy = y - iy, distance = 0;
        int[] target = {255, 215, 39};
        for (int channel = 0; channel < 3; channel++) {
            int shift = 16 - channel * 8;
            double top = (image.getRGB(ix, iy) >> shift & 255) * (1 - fx)
                    + (image.getRGB(ix + 1, iy) >> shift & 255) * fx;
            double bottom = (image.getRGB(ix, iy + 1) >> shift & 255) * (1 - fx)
                    + (image.getRGB(ix + 1, iy + 1) >> shift & 255) * fx;
            double error = top * (1 - fy) + bottom * fy - target[channel];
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
                JSONArray points = ((JSONObject) item).getJSONArray("points");
                if (points.length() < 2
                        || stationDistance(stations.get(link.getString("from")), points.getJSONArray(0).getDouble(0),
                                points.getJSONArray(0).getDouble(1)) > 16
                        || stationDistance(stations.get(link.getString("to")),
                                points.getJSONArray(points.length() - 1).getDouble(0),
                                points.getJSONArray(points.length() - 1).getDouble(1)) > 16) {
                    throw new IllegalStateException("Path lost its canonical endpoints: " + id);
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
