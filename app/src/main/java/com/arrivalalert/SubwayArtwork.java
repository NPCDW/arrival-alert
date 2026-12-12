package com.arrivalalert;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.util.Log;

import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RoutePath;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Native, offline drawing data for the explicitly allowlisted source map. */
final class SubwayArtwork {
    private static final String MAP_ID = "builtin:amap:beijing";
    private static final String ARTWORK_ID = "beijing-reference-20261212";
    private static final String DIRECTORY = "maps/beijing/";
    private static final int WHITE = 0xffffffff;
    private static final float LINE_WIDTH = 6f;
    private static final float REFERENCE_LINE_WIDTH = 8f;
    private static boolean loadAttempted;
    private static SubwayArtwork cached;

    private final Data data;
    private final RectF bounds;
    private final RectF backgroundBounds;
    private final Path referenceDetails = new Path();
    private final List<DrawPath> lines = new ArrayList<>();
    private final List<Badge> badges = new ArrayList<>();
    private final List<DrawStation> stations = new ArrayList<>();
    private final Map<String, float[]> stationBounds = new HashMap<>();
    private final Map<String, float[]> labelBounds = new HashMap<>();
    private final Map<Polyline, DrawPath> links = new HashMap<>();
    private final Bitmap background;
    private final Bitmap transferIcon;
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stationPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint badgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    static boolean isAllowed(String mapId, String artworkId) {
        return MAP_ID.equals(mapId) && ARTWORK_ID.equals(artworkId);
    }

    /** Both success and failure are cached; no parsing, asset reads or decoding occurs in onDraw. */
    static synchronized SubwayArtwork load(Context context, RouteMap map) {
        if (!isAllowed(map.id(), map.artworkId())) return null;
        if (!loadAttempted) {
            loadAttempted = true;
            try {
                String json;
                try (InputStream input = context.getAssets().open(DIRECTORY + "artwork.json")) {
                    ByteArrayOutputStream output = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                    json = output.toString(StandardCharsets.UTF_8.name());
                }
                Data data = parse(json);
                Bitmap icon;
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inScaled = false;
                try (InputStream input = context.getAssets().open(DIRECTORY + "transfer-station.png")) {
                    icon = BitmapFactory.decodeStream(input, null, options);
                }
                if (icon == null) throw new IOException("Invalid source transfer icon");
                Bitmap background = null;
                if (data.background != null) {
                    BitmapFactory.Options backgroundOptions = new BitmapFactory.Options();
                    backgroundOptions.inScaled = false;
                    backgroundOptions.inPreferredConfig = Bitmap.Config.RGB_565;
                    try (InputStream input = context.getAssets().open(data.background.asset)) {
                        background = BitmapFactory.decodeStream(input, null, backgroundOptions);
                    }
                    if (background == null || background.getWidth() != data.background.width
                            || background.getHeight() != data.background.height) {
                        throw new IOException("Invalid reference map dimensions");
                    }
                }
                cached = new SubwayArtwork(data, icon, background);
            } catch (IOException | JSONException | RuntimeException e) {
                Log.w("SubwayArtwork", "Source artwork unavailable; using the simplified map", e);
            }
        }
        // Do not apply source geometry to an edited or incompatible graph carrying the same ID.
        return cached != null && cached.data.matches(map) ? cached : null;
    }

    private SubwayArtwork(Data data, Bitmap transferIcon, Bitmap background) {
        this.data = data;
        this.transferIcon = transferIcon;
        this.background = background;
        backgroundBounds = new RectF(data.bounds[0], data.bounds[1], data.bounds[2], data.bounds[3]);
        bounds = new RectF(backgroundBounds);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        Typeface sans = Typeface.create("sans-serif", Typeface.NORMAL);
        textPaint.setTypeface(Build.VERSION.SDK_INT >= 28 ? Typeface.create(sans, 600, false)
                : Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setTextSize(data.background == null ? 12f : 20f);
        badgeTextPaint.setTypeface(sans);
        badgeTextPaint.setTextSize(12f);
        badgeTextPaint.setColor(WHITE);
        badgeTextPaint.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics metrics = textPaint.getFontMetrics();
        Paint.FontMetrics badgeMetrics = badgeTextPaint.getFontMetrics();
        for (Line line : data.lines) {
            lines.add(new DrawPath(line.path));
            for (int i = 0; i < line.labels.length; i += 2) {
                Badge badge = new Badge(line.name, line.path.color, line.labels[i], line.labels[i + 1]);
                badges.add(badge);
                bounds.union(badge.rect);
                float textHalfWidth = badgeTextPaint.measureText(badge.name) / 2f;
                bounds.union(badge.textX - textHalfWidth - 1, badge.baseline + badgeMetrics.ascent - 1,
                        badge.textX + textHalfWidth + 1, badge.baseline + badgeMetrics.descent + 1);
            }
        }
        for (Station station : data.stations.values()) {
            DrawStation drawing = new DrawStation(station);
            stations.add(drawing);
            float textWidth = textPaint.measureText(station.name);
            labelBounds.put(station.id, labelBounds(station, textWidth, metrics.ascent, metrics.descent));
            float[] detailBounds = stationBounds(station, textWidth, metrics.ascent, metrics.descent);
            stationBounds.put(station.id, detailBounds);
            bounds.union(detailBounds[0], detailBounds[1], detailBounds[2], detailBounds[3]);
            referenceDetails.addCircle(station.x, station.y, station.radius + 3f, Path.Direction.CW);
            if (station.labelBounds != null) {
                float[] label = station.labelBounds;
                referenceDetails.addRect(label[0], label[1], label[2], label[3], Path.Direction.CW);
            }
        }
        for (List<Polyline> paths : data.links.values()) {
            for (Polyline path : paths) links.put(path, new DrawPath(path));
        }
    }

    void copyBounds(RectF destination) {
        destination.set(bounds);
    }

    void copyRouteBounds(RectF destination, RouteGeometry route, int origin, int target) {
        float[] selected = route.bounds(data, stationBounds, origin, target);
        destination.set(selected[0], selected[1], selected[2], selected[3]);
    }

    void copyStationBounds(String id, RectF destination) {
        float[] selected = stationBounds.get(id);
        destination.set(selected[0], selected[1], selected[2], selected[3]);
    }

    /** Source text extents include the English line present in the full reference image. */
    boolean copyLabelBounds(String id, RectF destination) {
        float[] selected = labelBounds.get(id);
        if (selected == null) return false;
        destination.set(selected[0], selected[1], selected[2], selected[3]);
        return true;
    }

    void drawLines(Canvas canvas) {
        if (background != null) {
            canvas.drawBitmap(background, null, backgroundBounds, bitmapPaint);
            return;
        }
        linePaint.setStrokeWidth(data.lineWidth);
        for (DrawPath line : lines) {
            linePaint.setColor(line.geometry.color);
            canvas.drawPath(line.path, linePaint);
        }
    }

    /** Draws source icons, station text and line pills in the same world transform as the lines. */
    void drawDetails(Canvas canvas) {
        drawDetails(canvas, null);
    }

    /** A station filter retains native route details; the background already contains network details. */
    void drawDetails(Canvas canvas, Set<String> placeIds) {
        if (background != null && placeIds == null) {
            // Restore source details above route strokes, as with the native symbol/text layer.
            int save = canvas.save();
            canvas.clipPath(referenceDetails);
            canvas.drawBitmap(background, null, backgroundBounds, bitmapPaint);
            canvas.restoreToCount(save);
            return;
        }
        for (DrawStation drawing : stations) {
            Station station = drawing.station;
            if (placeIds != null && !placeIds.contains(station.id)) continue;
            if (station.transfer) {
                canvas.drawBitmap(transferIcon, null, drawing.iconRect, bitmapPaint);
            } else {
                // The declared radius includes the outer half of the two-unit source outline.
                float radius = Math.max(0, station.radius - 1f);
                stationPaint.setStyle(Paint.Style.FILL);
                stationPaint.setColor(WHITE);
                canvas.drawCircle(station.x, station.y, radius, stationPaint);
                stationPaint.setStyle(Paint.Style.STROKE);
                stationPaint.setStrokeWidth(2);
                stationPaint.setColor(station.color);
                canvas.drawCircle(station.x, station.y, radius, stationPaint);
            }
        }
        textPaint.setColor(0xff000000);
        for (DrawStation drawing : stations) {
            Station station = drawing.station;
            if (placeIds != null && !placeIds.contains(station.id)) continue;
            textPaint.setTextAlign("center".equals(station.labelAlign) ? Paint.Align.CENTER
                    : "right".equals(station.labelAlign) ? Paint.Align.RIGHT : Paint.Align.LEFT);
            canvas.drawText(station.name, station.labelX, station.labelY, textPaint);
        }
        if (placeIds != null) return;
        for (Badge badge : badges) {
            stationPaint.setStyle(Paint.Style.FILL);
            stationPaint.setColor(badge.color);
            canvas.drawRoundRect(badge.rect, 3, 3, stationPaint);
            canvas.drawText(badge.name, badge.textX, badge.baseline, badgeTextPaint);
        }
    }

    /**
     * A colored outer casing and white separator identify route state without replacing source color.
     * Every overlay follows the retained path belonging to this exact link, including intermediate bends.
     */
    void drawLink(Canvas canvas, RouteGeometry route, int index, RouteMap.Place from,
            RouteMap.Link link, int color, float screenStroke, float scale, float density) {
        List<Polyline> selected = route.paths(data);
        if (index < 0 || index >= selected.size() || from == null || link == null) return;
        DrawPath path = links.get(selected.get(index));
        if (path == null) return;
        float coreWidth = Math.max(data.lineWidth, 2f * density / scale);
        float whiteWidth = coreWidth + Math.max(2f, screenStroke * .35f / scale);
        float outerWidth = whiteWidth + Math.max(3f, screenStroke * .65f / scale);
        linePaint.setColor(color);
        linePaint.setStrokeWidth(outerWidth);
        canvas.drawPath(path.path, linePaint);
        linePaint.setColor(WHITE);
        linePaint.setStrokeWidth(whiteWidth);
        canvas.drawPath(path.path, linePaint);
        linePaint.setColor(path.geometry.color);
        linePaint.setStrokeWidth(coreWidth);
        canvas.drawPath(path.path, linePaint);
        if (path.geometry.length * scale < 32f * density) return;
        // Every retained path is stored in the map link's canonical from → to direction.
        boolean reversed = !link.from().equals(from.id());
        float size = Math.min(path.geometry.length * .2f, Math.max(7f, 5f * density / scale));
        int save = canvas.save();
        canvas.translate(path.geometry.midX, path.geometry.midY);
        canvas.scale(size, size);
        Path chevron = reversed ? path.reverseChevron : path.forwardChevron;
        linePaint.setStrokeWidth(3.5f * density / (scale * size));
        linePaint.setColor(color);
        canvas.drawPath(chevron, linePaint);
        linePaint.setStrokeWidth(1.6f * density / (scale * size));
        linePaint.setColor(WHITE);
        canvas.drawPath(chevron, linePaint);
        canvas.restoreToCount(save);
    }

    float stationRadius(String id) {
        Station station = data.stations.get(id);
        return station == null ? 0f : station.radius;
    }

    /** The route's links are indexed in saved order, even when traversing a ride in reverse. */
    static String routeLinkId(RoutePath route, int fromIndex, int toIndex) {
        if (fromIndex < 0 || toIndex < 0 || fromIndex >= route.placeIds().size()
                || toIndex >= route.placeIds().size() || Math.abs(fromIndex - toIndex) != 1) {
            throw new IllegalArgumentException("A route edge must join adjacent occurrences");
        }
        return route.linkIds().get(Math.min(fromIndex, toIndex));
    }

    /** Validates the saved walk without deduplicating repeated station or link occurrences. */
    static RouteGeometry selectRoute(RouteMap map, RoutePath route) {
        if (route == null || !map.id().equals(route.mapId())) return RouteGeometry.empty();
        List<RouteMap.Place> places = new ArrayList<>(route.placeIds().size());
        for (String id : route.placeIds()) {
            RouteMap.Place place = map.place(id);
            if (place == null) return RouteGeometry.empty();
            places.add(place);
        }
        List<RouteMap.Link> links = new ArrayList<>(route.linkIds().size());
        for (int i = 0; i < route.linkIds().size(); i++) {
            RouteMap.Link link = map.link(route.linkIds().get(i));
            String from = places.get(i).id();
            String to = places.get(i + 1).id();
            if (link == null || !(link.from().equals(from) && link.to().equals(to)
                    || link.from().equals(to) && link.to().equals(from))) return RouteGeometry.empty();
            links.add(link);
        }
        return new RouteGeometry(route, places, links);
    }

    /** Uses the same measured label and icon extents for full-network and route-only fitting. */
    static float[] stationBounds(Station station, float textWidth, float ascent, float descent) {
        GeometryBounds bounds = new GeometryBounds();
        bounds.include(station.x, station.y, station.radius);
        bounds.include(labelBounds(station, textWidth, ascent, descent));
        return bounds.values();
    }

    /** Measured Chinese names and optional bilingual source boxes both contribute to fitting. */
    static float[] labelBounds(Station station, float textWidth, float ascent, float descent) {
        float left = station.labelX - ("center".equals(station.labelAlign) ? textWidth / 2f
                : "right".equals(station.labelAlign) ? textWidth : 0f);
        GeometryBounds bounds = new GeometryBounds();
        bounds.include(new float[] {left - 1, station.labelY + ascent - 1,
                left + textWidth + 1, station.labelY + descent + 1});
        if (station.labelBounds != null) bounds.include(station.labelBounds);
        return bounds.values();
    }

    private static String labelAlign(int direction) {
        return direction == 0 || direction == 4 ? "center" : direction >= 5 ? "right" : "left";
    }

    static float labelOffsetX(int direction) {
        return direction == 0 || direction == 4 ? 0 : direction < 4 ? 14 : -14;
    }

    static float labelOffsetY(int direction) {
        return direction == 2 || direction == 6 ? 1 : direction == 0 || direction == 1 || direction == 7 ? -22 : 20;
    }

    static float pillWidth(String name) {
        return Math.min(name.length(), 6) * 12f + 6;
    }

    /** Pure parsing and geometry are separate from Android drawing to permit JVM verification. */
    static Data parse(String json) throws JSONException {
        JSONObject root = new JSONObject(json);
        float[] bounds = coordinates(root.getJSONArray("bounds"), 4);
        if (bounds[0] >= bounds[2] || bounds[1] >= bounds[3]) {
            throw new IllegalArgumentException("Invalid source artwork bounds");
        }
        Background background = null;
        if (root.has("background")) {
            JSONObject image = root.getJSONObject("background");
            background = new Background(image.getString("asset"), image.getInt("width"), image.getInt("height"));
        }
        List<Line> lines = new ArrayList<>();
        JSONArray rawLines = root.getJSONArray("lines");
        for (int i = 0; i < rawLines.length(); i++) {
            JSONObject line = rawLines.getJSONObject(i);
            lines.add(new Line(line.getString("id"), line.getString("name"),
                    polyline(line), points(line.getJSONArray("labels"), 0)));
        }
        if (lines.isEmpty()) throw new IllegalArgumentException("Source lines are empty");
        Map<String, Station> stations = new LinkedHashMap<>();
        JSONArray rawStations = root.getJSONArray("stations");
        for (int i = 0; i < rawStations.length(); i++) {
            JSONObject station = rawStations.getJSONObject(i);
            double direction = station.getDouble("labelDirection");
            if (direction < 0 || direction > 7 || direction != Math.rint(direction)) {
                throw new IllegalArgumentException("Invalid source label direction");
            }
            float x = finite(station.getDouble("x"));
            float y = finite(station.getDouble("y"));
            boolean transfer = station.getBoolean("transfer");
            boolean hasAnchor = background != null || station.has("labelX") || station.has("labelY")
                    || station.has("labelAlign");
            float labelX = hasAnchor ? finite(station.getDouble("labelX")) : x + labelOffsetX((int) direction);
            float labelY = hasAnchor ? finite(station.getDouble("labelY")) : y + labelOffsetY((int) direction);
            String alignment = hasAnchor ? station.getString("labelAlign") : labelAlign((int) direction);
            float radius = station.has("radius") ? finite(station.getDouble("radius")) : transfer ? 13f : 6f;
            float[] labelBounds = station.has("labelBounds")
                    ? coordinates(station.getJSONArray("labelBounds"), 4) : null;
            Station value = new Station(station.getString("id"), station.getString("name"), x, y,
                    (int) direction, transfer, color(station.getString("color")), labelX, labelY,
                    alignment, radius, labelBounds);
            if (stations.put(value.id, value) != null) throw new IllegalArgumentException("Duplicate source station");
        }
        if (stations.isEmpty()) throw new IllegalArgumentException("Source stations are empty");
        Map<String, List<Polyline>> links = new HashMap<>();
        JSONArray rawLinks = root.getJSONArray("links");
        for (int i = 0; i < rawLinks.length(); i++) {
            JSONObject link = rawLinks.getJSONObject(i);
            JSONArray rawPaths = link.getJSONArray("paths");
            List<Polyline> paths = new ArrayList<>(rawPaths.length());
            for (int j = 0; j < rawPaths.length(); j++) paths.add(polyline(rawPaths.getJSONObject(j)));
            if (paths.isEmpty() || links.put(link.getString("id"), Collections.unmodifiableList(paths)) != null) {
                throw new IllegalArgumentException("Missing or duplicate source link paths");
            }
        }
        return new Data(bounds, background, lines, stations, links);
    }

    private static Polyline polyline(JSONObject json) throws JSONException {
        return new Polyline(color(json.getString("color")), points(json.getJSONArray("points"), 2));
    }

    private static float[] points(JSONArray json, int minimum) throws JSONException {
        if (json.length() < minimum) throw new IllegalArgumentException("Source path has too few points");
        float[] result = new float[json.length() * 2];
        for (int i = 0; i < json.length(); i++) {
            float[] point = coordinates(json.getJSONArray(i), 2);
            result[i * 2] = point[0];
            result[i * 2 + 1] = point[1];
        }
        return result;
    }

    private static float[] coordinates(JSONArray json, int size) throws JSONException {
        if (json.length() != size) throw new IllegalArgumentException("Invalid source coordinates");
        float[] result = new float[size];
        for (int i = 0; i < size; i++) result[i] = finite(json.getDouble(i));
        return result;
    }

    private static float finite(double value) {
        float result = (float) value;
        if (!Float.isFinite(result)) throw new IllegalArgumentException("Source coordinates must be finite");
        return result;
    }

    private static int color(String value) {
        if (!value.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("Invalid source color");
        return 0xff000000 | Integer.parseInt(value.substring(1), 16);
    }

    static final class Background {
        final String asset;
        final int width;
        final int height;

        Background(String asset, int width, int height) {
            if (!"maps/beijing/reference-map.jpg".equals(asset) || width <= 0 || height <= 0) {
                throw new IllegalArgumentException("Invalid reference background");
            }
            this.asset = asset;
            this.width = width;
            this.height = height;
        }
    }

    static final class Data {
        final float[] bounds;
        final Background background;
        final float lineWidth;
        final List<Line> lines;
        final Map<String, Station> stations;
        final Map<String, List<Polyline>> links;

        Data(float[] bounds, List<Line> lines, Map<String, Station> stations, Map<String, List<Polyline>> links) {
            this(bounds, null, lines, stations, links);
        }

        Data(float[] bounds, Background background, List<Line> lines, Map<String, Station> stations,
                Map<String, List<Polyline>> links) {
            this.bounds = bounds;
            this.background = background;
            lineWidth = background == null ? LINE_WIDTH : REFERENCE_LINE_WIDTH;
            this.lines = Collections.unmodifiableList(lines);
            this.stations = Collections.unmodifiableMap(stations);
            this.links = Collections.unmodifiableMap(links);
        }

        boolean matches(RouteMap map) {
            for (RouteMap.Place place : map.places()) {
                Station station = stations.get(place.id());
                if (station == null || Math.abs(station.x - place.x()) > .01f
                        || Math.abs(station.y - place.y()) > .01f) return false;
            }
            for (RouteMap.Link link : map.links()) {
                List<Polyline> paths = links.get(link.id());
                if (paths == null || paths.isEmpty()) return false;
                Station from = stations.get(link.from());
                Station to = stations.get(link.to());
                for (Polyline path : paths) {
                    // Source symbols may be offset from their track anchors, including 1-unit rounding.
                    if (!path.joins(from.x, from.y, to.x, to.y,
                            from.transfer ? Math.max(16f, from.radius + 3f) : Math.max(2f, from.radius),
                            to.transfer ? Math.max(16f, to.radius + 3f) : Math.max(2f, to.radius))) return false;
                }
            }
            return true;
        }
    }

    /** Pure route selection shared by drawing, fitting, hit testing and accessibility choices. */
    static final class RouteGeometry {
        final RoutePath route;
        final List<RouteMap.Place> places; // Saved occurrence order, including revisits.
        final List<RouteMap.Place> uniquePlaces;
        final List<RouteMap.Link> links; // Saved edge occurrence order, including reversals.
        private Data selectedArtwork;
        private List<Polyline> selectedPaths = Collections.emptyList();

        RouteGeometry(RoutePath route, List<RouteMap.Place> places, List<RouteMap.Link> links) {
            this.route = route;
            this.places = Collections.unmodifiableList(places);
            this.links = Collections.unmodifiableList(links);
            Map<String, RouteMap.Place> unique = new LinkedHashMap<>();
            for (RouteMap.Place place : places) unique.put(place.id(), place);
            uniquePlaces = Collections.unmodifiableList(new ArrayList<>(unique.values()));
        }

        static RouteGeometry empty() {
            return new RouteGeometry(null, Collections.emptyList(), Collections.emptyList());
        }

        /** Choose one track per occurrence, minimizing line changes across the complete saved walk. */
        List<Polyline> paths(Data artwork) {
            if (artwork == selectedArtwork) return selectedPaths;
            selectedArtwork = artwork;
            selectedPaths = Collections.emptyList();
            if (artwork == null || links.isEmpty()) return selectedPaths;
            List<List<Polyline>> choices = new ArrayList<>(links.size());
            List<int[]> previous = new ArrayList<>(links.size());
            int[] costs = new int[0];
            for (int i = 0; i < links.size(); i++) {
                List<Polyline> retained = artwork.links.get(links.get(i).id());
                if (retained == null || retained.isEmpty()) return selectedPaths;
                choices.add(retained);
                int[] nextCosts = new int[retained.size()];
                int[] predecessors = new int[retained.size()];
                for (int j = 0; j < retained.size(); j++) {
                    if (i == 0) continue;
                    nextCosts[j] = Integer.MAX_VALUE;
                    for (int k = 0; k < costs.length; k++) {
                        int changes = costs[k] + (choices.get(i - 1).get(k).color == retained.get(j).color ? 0 : 1);
                        if (changes < nextCosts[j]) {
                            nextCosts[j] = changes;
                            predecessors[j] = k;
                        }
                    }
                }
                previous.add(predecessors);
                costs = nextCosts;
            }
            int best = 0;
            for (int i = 1; i < costs.length; i++) if (costs[i] < costs[best]) best = i;
            List<Polyline> result = new ArrayList<>(Collections.nCopies(links.size(), null));
            for (int i = links.size() - 1; i >= 0; i--) {
                result.set(i, choices.get(i).get(best));
                best = previous.get(i)[best];
            }
            selectedPaths = Collections.unmodifiableList(result);
            return selectedPaths;
        }

        float[] bounds(Data artwork, Map<String, float[]> detailBounds) {
            return bounds(artwork, detailBounds, 0, places.size() - 1);
        }

        /** Fit the selected occurrences without changing track choices made for the complete walk. */
        float[] bounds(Data artwork, Map<String, float[]> detailBounds, int origin, int target) {
            GeometryBounds bounds = new GeometryBounds();
            if (places.isEmpty()) return bounds.values();
            int first = Math.min(origin, target);
            int last = Math.max(origin, target);
            if (first < 0 || last >= places.size()) throw new IllegalArgumentException("Invalid route range");
            for (int i = first; i <= last; i++) {
                RouteMap.Place place = places.get(i);
                Station station = artwork == null ? null : artwork.stations.get(place.id());
                bounds.include(place.x(), place.y(), station == null ? 0 : station.radius);
                float[] details = detailBounds.get(place.id());
                if (details != null) bounds.include(details);
            }
            List<Polyline> paths = paths(artwork);
            for (int i = first; i < last && i < paths.size(); i++) {
                Polyline path = paths.get(i);
                for (int j = 0; j < path.points.length; j += 2) {
                    bounds.include(path.points[j], path.points[j + 1], artwork.lineWidth / 2f);
                }
            }
            return bounds.values();
        }
    }

    private static final class GeometryBounds {
        private float left = Float.POSITIVE_INFINITY;
        private float top = Float.POSITIVE_INFINITY;
        private float right = Float.NEGATIVE_INFINITY;
        private float bottom = Float.NEGATIVE_INFINITY;

        void include(float x, float y, float radius) {
            left = Math.min(left, x - radius);
            top = Math.min(top, y - radius);
            right = Math.max(right, x + radius);
            bottom = Math.max(bottom, y + radius);
        }

        void include(float[] rectangle) {
            include(rectangle[0], rectangle[1], 0);
            include(rectangle[2], rectangle[3], 0);
        }

        float[] values() {
            return left == Float.POSITIVE_INFINITY ? new float[] {-40, -40, 40, 40}
                    : new float[] {left, top, right, bottom};
        }
    }

    static final class Line {
        final String id;
        final String name;
        final Polyline path;
        final float[] labels;

        Line(String id, String name, Polyline path, float[] labels) {
            this.id = id;
            this.name = name;
            this.path = path;
            this.labels = labels;
        }
    }

    static final class Station {
        final String id;
        final String name;
        final float x;
        final float y;
        final int labelDirection;
        final boolean transfer;
        final int color;
        final float labelX;
        final float labelY;
        final String labelAlign;
        final float radius;
        final float[] labelBounds;

        Station(String id, String name, float x, float y, int labelDirection, boolean transfer, int color) {
            this(id, name, x, y, labelDirection, transfer, color, x + labelOffsetX(labelDirection),
                    y + labelOffsetY(labelDirection), labelAlign(labelDirection), transfer ? 13f : 6f, null);
        }

        Station(String id, String name, float x, float y, int labelDirection, boolean transfer, int color,
                float labelX, float labelY, String labelAlign, float radius, float[] labelBounds) {
            if (!("left".equals(labelAlign) || "center".equals(labelAlign) || "right".equals(labelAlign))
                    || !Float.isFinite(radius) || radius <= 0 || !Float.isFinite(labelX) || !Float.isFinite(labelY)) {
                throw new IllegalArgumentException("Invalid source station style");
            }
            if (labelBounds != null && (labelBounds.length != 4 || labelBounds[0] >= labelBounds[2]
                    || labelBounds[1] >= labelBounds[3])) {
                throw new IllegalArgumentException("Invalid source station label bounds");
            }
            this.id = id;
            this.name = name;
            this.x = x;
            this.y = y;
            this.labelDirection = labelDirection;
            this.transfer = transfer;
            this.color = color;
            this.labelX = labelX;
            this.labelY = labelY;
            this.labelAlign = labelAlign;
            this.radius = radius;
            this.labelBounds = labelBounds == null ? null : labelBounds.clone();
        }
    }

    static final class Polyline {
        final int color;
        final float[] points;
        final float length;
        final float midX;
        final float midY;
        final float tangentX;
        final float tangentY;

        Polyline(int color, float[] points) {
            this.color = color;
            this.points = points;
            float total = 0;
            for (int i = 2; i < points.length; i += 2) {
                total += (float) Math.hypot(points[i] - points[i - 2], points[i + 1] - points[i - 1]);
            }
            if (!Float.isFinite(total)) throw new IllegalArgumentException("Source path is too long");
            length = total;
            float remaining = total / 2f;
            float x = points[0], y = points[1], ux = 1, uy = 0;
            for (int i = 2; i < points.length; i += 2) {
                float dx = points[i] - points[i - 2];
                float dy = points[i + 1] - points[i - 1];
                float segment = (float) Math.hypot(dx, dy);
                if (segment == 0) continue;
                if (remaining <= segment) {
                    ux = dx / segment;
                    uy = dy / segment;
                    x = points[i - 2] + ux * remaining;
                    y = points[i - 1] + uy * remaining;
                    break;
                }
                remaining -= segment;
            }
            midX = x;
            midY = y;
            tangentX = ux;
            tangentY = uy;
        }

        boolean joins(float fromX, float fromY, float toX, float toY, float fromTolerance, float toTolerance) {
            int end = points.length - 2;
            return distance(fromX, fromY, points[0], points[1]) <= fromTolerance
                    && distance(toX, toY, points[end], points[end + 1]) <= toTolerance
                    || distance(toX, toY, points[0], points[1]) <= toTolerance
                    && distance(fromX, fromY, points[end], points[end + 1]) <= fromTolerance;
        }

        private static double distance(float ax, float ay, float bx, float by) {
            return Math.hypot((double) ax - bx, (double) ay - by);
        }
    }

    private static final class DrawPath {
        final Polyline geometry;
        final Path path = new Path();
        final Path forwardChevron;
        final Path reverseChevron;

        DrawPath(Polyline geometry) {
            this.geometry = geometry;
            path.moveTo(geometry.points[0], geometry.points[1]);
            for (int i = 2; i < geometry.points.length; i += 2) {
                path.lineTo(geometry.points[i], geometry.points[i + 1]);
            }
            forwardChevron = chevron(geometry.tangentX, geometry.tangentY);
            reverseChevron = chevron(-geometry.tangentX, -geometry.tangentY);
        }

        private static Path chevron(float ux, float uy) {
            Path result = new Path();
            result.moveTo(-ux - uy * .65f, -uy + ux * .65f);
            result.lineTo(ux * .5f, uy * .5f);
            result.lineTo(-ux + uy * .65f, -uy - ux * .65f);
            return result;
        }
    }

    private static final class DrawStation {
        final Station station;
        final RectF iconRect;

        DrawStation(Station station) {
            this.station = station;
            float radius = station.radius;
            iconRect = new RectF(station.x - radius, station.y - radius, station.x + radius, station.y + radius);
        }
    }

    /** Pure badge geometry: source anchors describe the left edge, with text centered in the pill. */
    static final class BadgeGeometry {
        final float[] bounds;
        final float textX;
        final float baseline;

        BadgeGeometry(String name, float x, float y) {
            float width = pillWidth(name);
            bounds = new float[] {x, y - 15, x + width, y + 5};
            textX = x + width / 2f;
            baseline = y - 1;
        }
    }

    private static final class Badge {
        final String name;
        final int color;
        final RectF rect;
        final float textX;
        final float baseline;

        Badge(String name, int color, float x, float y) {
            this.name = name;
            this.color = color;
            BadgeGeometry geometry = new BadgeGeometry(name, x, y);
            textX = geometry.textX;
            baseline = geometry.baseline;
            rect = new RectF(geometry.bounds[0], geometry.bounds[1], geometry.bounds[2], geometry.bounds[3]);
        }
    }
}
