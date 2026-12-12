package com.arrivalalert;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;

import com.arrivalalert.core.RidePlan;
import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RouteMap.Link;
import com.arrivalalert.core.RouteMap.Place;
import com.arrivalalert.core.RoutePath;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/** A schematic network. Coordinates and progress never represent a GPS position. */
@SuppressLint("ViewConstructor") // Programmatic view: every instance requires its source map.
public final class RouteMapView extends View {
    private static final int BASE = 0xffb5c9c0;
    private static final int SAVED = 0xff66aa96;
    private static final int PROGRESS = 0xffb66a15;
    private static final int NEXT = 0xff286b97;
    private static final float MIN_ZOOM = .45f;
    private static final float MAX_ZOOM = 100f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();
    private final ScaleGestureDetector scaleDetector;
    private final int touchSlop;
    private final float density;
    private final float textSize;
    private final RectF mapBounds = new RectF();
    private final Map<String, PointF> points = new HashMap<>();
    private final Set<String> routePlaces = new HashSet<>();
    private final Set<String> monitored = new HashSet<>();
    private final Set<String> via = new HashSet<>();
    private RouteMap map;
    private SubwayArtwork artwork;
    private RoutePath route;
    private SubwayArtwork.RouteGeometry routeGeometry = SubwayArtwork.RouteGeometry.empty();
    private boolean routeOnly;
    private boolean hasControlPlaces;
    private String controlOrigin;
    private String controlTarget;
    private List<String> controlVias = Collections.emptyList();
    private RidePlan ride;
    private int stationIndex = -1;
    private String selectedId;
    private Consumer<String> onPlaceClick;
    private float centerX;
    private float centerY;
    private float zoom = 1f;
    private boolean viewportReady;
    private boolean viewportChanged;
    private boolean routeViewportFit;
    private float lastX;
    private float lastY;
    private float downX;
    private float downY;
    private boolean moved;
    private boolean multiTouch;
    private List<Place> clickedPlaces = Collections.emptyList();

    public RouteMapView(Context context, RouteMap map) {
        super(context);
        this.map = Objects.requireNonNull(map);
        density = context.getResources().getDisplayMetrics().density;
        textSize = 12 * context.getResources().getDisplayMetrics().scaledDensity;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        artwork = SubwayArtwork.load(context, map);
        setBackground(Ui.round(context, artwork == null ? Ui.PAPER : Ui.WHITE, 14, 0));
        setForeground(Ui.round(context, 0, 14, Ui.BORDER));
        setClipToOutline(true);
        updateBounds();
        setFocusable(true);
        setClickable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector detector) {
                moved = true;
                multiTouch = true;
                return true;
            }

            @Override public boolean onScale(ScaleGestureDetector detector) {
                zoomAt(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }
        });
        updateDescription();
    }

    /** Passing null (or an incompatible path) clears the candidate and any previous ride overlay. */
    public void setRoute(RoutePath route) {
        RoutePath previous = this.route;
        boolean hadRide = ride != null;
        routeGeometry = SubwayArtwork.selectRoute(map, route);
        this.route = routeGeometry.route;
        ride = null;
        stationIndex = -1;
        if (routeOnly) updateBounds();
        if (!samePath(previous, this.route) || hadRide) {
            if (this.route == null) resetViewport();
            else fitRouteViewport();
        }
        updateDescription();
        invalidate();
    }

    private static boolean samePath(RoutePath first, RoutePath second) {
        return first == second || first != null && second != null
                && first.mapId().equals(second.mapId())
                && first.placeIds().equals(second.placeIds()) && first.linkIds().equals(second.linkIds());
    }

    /**
     * Opt-in saved-route preview. The default is the full network used by editors and ride views.
     * Changing modes refits the viewport; a null route in route-only mode displays no network.
     */
    public void setRouteOnly(boolean routeOnly) {
        if (this.routeOnly == routeOnly) return;
        this.routeOnly = routeOnly;
        updateBounds();
        resetViewport();
        updateDescription();
    }

    /** Draft controls remain visible even when no connecting route can currently be planned. */
    void setControlPlaces(String originId, String targetId, List<String> viaIds) {
        boolean fittedControls = route == null && routeViewportFit && hasControlEndpoints();
        List<String> selectedVias = viaIds == null ? Collections.emptyList() : new ArrayList<>(viaIds);
        boolean changed = !hasControlPlaces || !Objects.equals(controlOrigin, originId)
                || !Objects.equals(controlTarget, targetId) || !controlVias.equals(selectedVias);
        hasControlPlaces = true;
        controlOrigin = originId;
        controlTarget = targetId;
        controlVias = selectedVias;
        if (changed && route == null) {
            if (hasControlEndpoints()) fitRouteViewport();
            else if (fittedControls) resetViewport();
        }
        updateDescription();
        invalidate();
    }

    private boolean hasControlEndpoints() {
        return hasControlPlaces && map.place(controlOrigin) != null && map.place(controlTarget) != null;
    }

    /** A negative station index means the estimate is unavailable, not that the ride is at its origin. */
    public void setRide(RidePlan ride, int stationIndex) {
        RoutePath previous = route;
        RidePlan previousRide = this.ride;
        this.ride = ride != null && ride.map() != null && map.id().equals(ride.map().id()) ? ride : null;
        if (this.ride != null) {
            routeGeometry = SubwayArtwork.selectRoute(map, this.ride.route());
            route = routeGeometry.route;
            if (route == null) this.ride = null;
        }
        if (this.ride != null) {
            this.stationIndex = stationIndex >= 0 && this.ride.containsStation(stationIndex)
                    ? stationIndex : -1;
        } else {
            this.stationIndex = -1;
        }
        boolean rangeChanged = previousRide == null ? this.ride != null : this.ride == null
                || previousRide.origin() != this.ride.origin() || previousRide.target() != this.ride.target();
        if (!samePath(previous, route) || rangeChanged) {
            if (routeOnly) updateBounds();
            if (route == null) resetViewport();
            else fitRouteViewport();
        }
        updateDescription();
        invalidate();
    }

    public void setOnPlaceClickListener(Consumer<String> listener) {
        onPlaceClick = listener;
        updateDescription();
    }

    /** Fit the selected journey while keeping the complete network visible and selectable. */
    void fitRouteViewport() {
        if (route == null && !hasControlEndpoints()) return;
        routeViewportFit = true;
        viewportReady = false;
        viewportChanged = false;
        ensureViewport();
        invalidate();
    }

    public void resetViewport() {
        routeViewportFit = false;
        zoom = 1f;
        viewportReady = false;
        viewportChanged = false;
        ensureViewport();
        invalidate();
    }

    // The editor updates its in-memory draft without recreating this view or losing the viewport.
    void setMap(RouteMap map) {
        this.map = Objects.requireNonNull(map);
        artwork = SubwayArtwork.load(getContext(), map);
        setBackground(Ui.round(getContext(), artwork == null ? Ui.PAPER : Ui.WHITE, 14, 0));
        routeGeometry = SubwayArtwork.selectRoute(map, route);
        route = routeGeometry.route;
        if (route == null) {
            ride = null;
            stationIndex = -1;
        }
        updateBounds();
        if (routeOnly || routeViewportFit && route == null) resetViewport();
        else if (!viewportChanged) viewportReady = false;
        updateDescription();
        invalidate();
    }

    void setSelectedPlace(String id) {
        selectedId = id;
        invalidate();
    }

    void focusPlace(String id) {
        Place place = map.place(id);
        if (place == null || routeOnly && !routeGeometry.uniquePlaces.contains(place)
                || getWidth() == 0 || getHeight() == 0) return;
        ensureViewport();
        PointF point = screen(place);
        float margin = dp(34);
        if (point.x < margin || point.x > getWidth() - margin
                || point.y < margin || point.y > getHeight() - margin) {
            centerX = place.x();
            centerY = place.y();
            viewportChanged = true;
            routeViewportFit = false;
            invalidate();
        }
    }

    Bundle saveViewport() {
        Bundle state = new Bundle();
        state.putFloat("zoom", zoom);
        state.putFloat("centerX", centerX);
        state.putFloat("centerY", centerY);
        state.putBoolean("ready", viewportReady);
        state.putBoolean("changed", viewportChanged);
        state.putBoolean("routeOnly", routeOnly);
        state.putBoolean("routeFit", routeViewportFit);
        return state;
    }

    void restoreViewport(Bundle state) {
        if (state == null) return;
        if (state.getBoolean("routeOnly") != routeOnly) {
            resetViewport();
            return;
        }
        float restoredZoom = state.getFloat("zoom", 1f);
        float x = state.getFloat("centerX");
        float y = state.getFloat("centerY");
        if (!Float.isFinite(restoredZoom) || !Float.isFinite(x) || !Float.isFinite(y)) return;
        routeViewportFit = (route != null || hasControlEndpoints())
                && (state.containsKey("routeFit") ? state.getBoolean("routeFit") : !state.getBoolean("changed"));
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, restoredZoom));
        centerX = x;
        centerY = y;
        viewportChanged = !routeViewportFit && state.getBoolean("changed");
        viewportReady = !routeViewportFit && state.getBoolean("ready") && viewportChanged;
        ensureViewport();
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (!viewportChanged) viewportReady = false;
        ensureViewport();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (getWidth() == 0 || getHeight() == 0) return;
        ensureViewport();
        points.clear();
        for (Place place : displayedPlaces()) points.put(place.id(), screen(place));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setTextAlign(Paint.Align.LEFT);
        routePlaces.clear();
        monitored.clear();
        via.clear();
        if (route != null) routePlaces.addAll(route.placeIds());
        via.addAll(controlViaIds());
        if (hasRide()) {
            for (int i = ride.origin(); ; i += ride.direction().step()) {
                monitored.add(route.placeIds().get(i));
                if (i == ride.target()) break;
            }
        }
        if (artwork == null) {
            if (!routeOnly) {
                for (Link link : map.links()) segment(canvas, link.from(), link.to(), BASE, dp(2.5f), false);
            }
            drawRouteSegments(canvas);
        } else {
            int save = canvas.save();
            float scale = scale();
            canvas.translate(getWidth() / 2f, getHeight() / 2f);
            canvas.scale(scale, scale);
            canvas.translate(-centerX, -centerY);
            if (!routeOnly) artwork.drawLines(canvas);
            drawRouteSegments(canvas);
            // Source station symbols and text remain above the highlighted track geometry.
            if (routeOnly) artwork.drawDetails(canvas, routePlaces);
            else artwork.drawDetails(canvas);
            canvas.restoreToCount(save);
        }

        String current = currentId();
        String next = nextId();
        for (Place place : displayedPlaces()) {
            PointF point = points.get(place.id());
            float sourceRadius = artwork == null ? 0 : artwork.stationRadius(place.id()) * scale();
            if (!visible(point, Math.max(dp(20), sourceRadius))) continue;
            if (artwork == null) {
                boolean onRoute = routePlaces.contains(place.id());
                float radius = dp(onRoute ? 5.5f : 4f);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(monitored.contains(place.id()) ? Ui.ACCENT : onRoute ? SAVED : BASE);
                canvas.drawCircle(point.x, point.y, radius + dp(2), paint);
                paint.setColor(Ui.WHITE);
                canvas.drawCircle(point.x, point.y, radius, paint);
                if (via.contains(place.id())) {
                    paint.setColor(Ui.ACCENT);
                    canvas.drawCircle(point.x, point.y, dp(2), paint);
                }
            }
            if (isEndpoint(place.id()) || via.contains(place.id())) {
                if (artwork != null || hasControlPlaces) {
                    ring(canvas, point, Ui.ACCENT, Math.max(dp(8), sourceRadius + dp(2)));
                }
            }
            if (place.id().equals(selectedId)) ring(canvas, point, Ui.ACCENT, Math.max(dp(12), sourceRadius + dp(4)));
            if (place.id().equals(next)) ring(canvas, point, NEXT, Math.max(dp(10), sourceRadius + dp(3)));
            if (place.id().equals(current)) {
                ring(canvas, point, PROGRESS, Math.max(dp(12), sourceRadius + dp(4)));
                if (artwork == null) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(PROGRESS);
                    canvas.drawCircle(point.x, point.y, dp(5), paint);
                }
            }
        }
        drawLabels(canvas, current, next);
        drawNotice(canvas);
    }

    private void drawRouteSegments(Canvas canvas) {
        if (route == null) return;
        for (int i = 0; i + 1 < route.placeIds().size(); i++) {
            routeSegment(canvas, i, i + 1, SAVED, dp(5));
        }
        if (!hasRide()) return;
        int step = ride.direction().step();
        for (int i = ride.origin(); i != ride.target(); i += step) {
            routeSegment(canvas, i, i + step, Ui.ACCENT, dp(7));
        }
        if (stationIndex >= 0) {
            for (int i = ride.origin(); i != stationIndex; i += step) {
                routeSegment(canvas, i, i + step, PROGRESS, dp(5));
            }
        }
    }

    private void routeSegment(Canvas canvas, int fromIndex, int toIndex, int color, float stroke) {
        String id = SubwayArtwork.routeLinkId(route, fromIndex, toIndex);
        Link link = map.link(id);
        String from = route.placeIds().get(fromIndex);
        String to = route.placeIds().get(toIndex);
        if (link == null || !(link.from().equals(from) && link.to().equals(to)
                || link.from().equals(to) && link.to().equals(from))) return;
        if (artwork == null) segment(canvas, from, to, color, stroke, true);
        else artwork.drawLink(canvas, routeGeometry, Math.min(fromIndex, toIndex), map.place(from),
                link, color, stroke, scale(), density);
    }

    private String controlOriginId() {
        return hasControlPlaces ? controlOrigin : route == null ? null : route.placeIds().get(0);
    }

    private String controlTargetId() {
        return hasControlPlaces ? controlTarget : route == null ? null : route.placeIds().get(route.placeIds().size() - 1);
    }

    private List<String> controlViaIds() {
        return hasControlPlaces ? controlVias : route == null ? Collections.emptyList() : route.viaIds();
    }

    private boolean isEndpoint(String id) {
        return id.equals(controlOriginId()) || id.equals(controlTargetId())
                || hasRide() && (id.equals(route.placeIds().get(ride.origin()))
                || id.equals(route.placeIds().get(ride.target())));
    }

    private List<Place> displayedPlaces() {
        return routeOnly ? routeGeometry.uniquePlaces : map.places();
    }

    private void drawLabels(Canvas canvas, String current, String next) {
        LinkedHashSet<String> order = new LinkedHashSet<>();
        if (current != null) order.add(current);
        if (next != null) order.add(next);
        if (selectedId != null) order.add(selectedId);
        if (hasRide()) {
            order.add(route.placeIds().get(ride.origin()));
            order.add(route.placeIds().get(ride.target()));
        }
        if (controlOriginId() != null) order.add(controlOriginId());
        if (controlTargetId() != null) order.add(controlTargetId());
        order.addAll(controlViaIds());
        if (artwork == null && route != null) order.addAll(route.placeIds());
        if (artwork == null) for (Place place : displayedPlaces()) order.add(place.id());
        List<RectF> occupied = new ArrayList<>();
        occupied.add(new RectF(0, getHeight() - dp(25), getWidth(), getHeight()));
        if (ride != null) occupied.add(new RectF(0, 0, getWidth(), dp(35)));
        // Keep labels away from visible source names as well as station symbols.
        RectF sourceLabel = new RectF();
        float scale = scale();
        for (Place place : displayedPlaces()) {
            PointF point = points.get(place.id());
            float radius = artwork == null ? dp(8)
                    : Math.max(dp(8), artwork.stationRadius(place.id()) * scale + dp(2));
            if (visible(point, radius)) occupied.add(new RectF(point.x - radius, point.y - radius,
                    point.x + radius, point.y + radius));
            if (artwork != null && artwork.copyLabelBounds(place.id(), sourceLabel)) {
                float left = getWidth() / 2f + (sourceLabel.left - centerX) * scale;
                float top = getHeight() / 2f + (sourceLabel.top - centerY) * scale;
                float right = getWidth() / 2f + (sourceLabel.right - centerX) * scale;
                float bottom = getHeight() / 2f + (sourceLabel.bottom - centerY) * scale;
                if (right >= 0 && left <= getWidth() && bottom >= 0 && top <= getHeight()) {
                    occupied.add(new RectF(left - dp(2), top - dp(2), right + dp(2), bottom + dp(2)));
                }
            }
        }
        paint.setTextSize(textSize);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float lineHeight = metrics.descent - metrics.ascent;
        for (String id : order) {
            PointF point = points.get(id);
            if (point == null || !visible(point, dp(4))) continue;
            String role = role(id, current, next);
            paint.setTypeface(role.isEmpty() ? android.graphics.Typeface.DEFAULT : android.graphics.Typeface.DEFAULT_BOLD);
            String label = ellipsize(map.placeLabel(id), Math.min(dp(164), getWidth() * .57f));
            String caption = role.isEmpty() ? label : ellipsize(role + " · " + label,
                    Math.min(dp(210), getWidth() * .7f));
            float width = paint.measureText(caption) + dp(10);
            float height = lineHeight + dp(5);
            float gap = artwork == null ? dp(15)
                    : Math.max(dp(15), artwork.stationRadius(id) * scale + dp(8));
            float[][] candidates = {
                    {point.x + gap, point.y - height / 2}, {point.x - gap - width, point.y - height / 2},
                    {point.x - width / 2, point.y + gap}, {point.x - width / 2, point.y - gap - height},
                    {point.x + gap, point.y + gap}, {point.x - gap - width, point.y - gap - height},
                    {point.x + gap, point.y - gap - height}, {point.x - gap - width, point.y + gap}
            };
            RectF box = null;
            for (float[] candidate : candidates) {
                RectF test = new RectF(candidate[0], candidate[1], candidate[0] + width, candidate[1] + height);
                if (test.left < dp(3) || test.top < dp(3) || test.right > getWidth() - dp(3)
                        || test.bottom > getHeight() - dp(3)) continue;
                boolean overlaps = false;
                for (RectF used : occupied) {
                    if (RectF.intersects(test, used)) { overlaps = true; break; }
                }
                if (!overlaps) { box = test; break; }
            }
            if (box == null) continue; // Dense areas reveal more labels as the user zooms in.
            occupied.add(new RectF(box.left - dp(2), box.top - dp(2), box.right + dp(2), box.bottom + dp(2)));
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(id.equals(current) ? Ui.ALERT_BG : 0xf5ffffff);
            canvas.drawRoundRect(box, dp(5), dp(5), paint);
            paint.setColor(id.equals(current) ? PROGRESS : id.equals(next) ? NEXT : role.isEmpty() ? Ui.INK : Ui.ACCENT);
            canvas.drawText(caption, box.left + dp(5), box.top + dp(2.5f) - metrics.ascent, paint);
        }
        paint.setTypeface(android.graphics.Typeface.DEFAULT);
    }

    private void drawNotice(Canvas canvas) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(android.graphics.Typeface.DEFAULT);
        paint.setTextSize(textSize);
        if (ride != null) {
            String value = stationIndex < 0 ? "当前站待确认 · 站点为估算，非 GPS 定位"
                    : nextId() == null ? "估算已到提醒终点：" + map.placeLabel(currentId())
                    : "估算当前：" + map.placeLabel(currentId()) + " → 下一：" + map.placeLabel(nextId());
            paint.setColor(Ui.WHITE);
            canvas.drawRoundRect(new RectF(dp(5), dp(5), getWidth() - dp(5), dp(32)), dp(7), dp(7), paint);
            paint.setColor(Ui.INK);
            canvas.drawText(ellipsize(value, getWidth() - dp(22)), dp(11), dp(23), paint);
        }
        paint.setColor(artwork == null ? Ui.PAPER : Ui.WHITE);
        canvas.drawRect(0, getHeight() - dp(24), getWidth(), getHeight(), paint);
        paint.setColor(Ui.MUTED);
        paint.setTextSize(textSize * .88f);
        String hint = artwork == null && !map.artworkId().isEmpty()
                ? "原图资源不可用 · 已显示简化线路图 · 可缩放平移"
                : ride == null ? "示意图 · 双指缩放，单指平移 · 放大可看密集标签" : "站点为估算，非 GPS 定位 · 可缩放平移";
        canvas.drawText(ellipsize(hint, getWidth() - dp(16)), dp(8), getHeight() - dp(8), paint);
    }

    private String role(String id, String current, String next) {
        List<String> roles = new ArrayList<>();
        if (id.equals(current)) roles.add("当前估算");
        if (id.equals(next)) roles.add("下一地点");
        if (id.equals(selectedId)) roles.add("已选");
        if (hasRide()) {
            if (id.equals(route.placeIds().get(ride.origin()))) roles.add("上车");
            if (id.equals(route.placeIds().get(ride.target()))) roles.add("提醒终点");
        }
        if (id.equals(controlOriginId())) roles.add("起点");
        if (id.equals(controlTargetId())) roles.add("终点");
        List<String> viaIds = controlViaIds();
        for (int i = 0; i < viaIds.size(); i++) {
            if (id.equals(viaIds.get(i))) roles.add("途经" + (i + 1));
        }
        return String.join(" / ", roles);
    }

    private void segment(Canvas canvas, String from, String to, int color, float stroke, boolean direction) {
        PointF a = points.get(from);
        PointF b = points.get(to);
        if (a == null || b == null) return;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setColor(color);
        canvas.drawLine(a.x, a.y, b.x, b.y, paint);
        float length = (float) Math.hypot(b.x - a.x, b.y - a.y);
        if (!direction || length < dp(32)) return;
        float ux = (b.x - a.x) / length;
        float uy = (b.y - a.y) / length;
        float x = (a.x + b.x) * .5f;
        float y = (a.y + b.y) * .5f;
        float size = dp(6);
        arrow.reset();
        arrow.moveTo(x - ux * size - uy * size * .65f, y - uy * size + ux * size * .65f);
        arrow.lineTo(x + ux * size * .5f, y + uy * size * .5f);
        arrow.lineTo(x - ux * size + uy * size * .65f, y - uy * size - ux * size * .65f);
        paint.setColor(color == SAVED ? Ui.ACCENT : Ui.WHITE);
        paint.setStrokeWidth(dp(1.8f));
        canvas.drawPath(arrow, paint);
    }

    private void ring(Canvas canvas, PointF point, int color, float radius) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2.5f));
        paint.setColor(color);
        canvas.drawCircle(point.x, point.y, radius, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void ensureViewport() {
        if (viewportReady || getWidth() == 0 || getHeight() == 0) return;
        RectF bounds = worldBounds();
        if (routeViewportFit && (route != null || hasControlEndpoints())) {
            bounds = new RectF();
            copyRouteBounds(bounds);
            zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, fitScale(bounds) / fitScale(worldBounds())));
        }
        centerX = bounds.centerX();
        centerY = bounds.centerY();
        viewportReady = true;
    }

    private void copyRouteBounds(RectF destination) {
        if (route != null) {
            int origin = hasRide() ? ride.origin() : 0;
            int target = hasRide() ? ride.target() : route.placeIds().size() - 1;
            if (artwork != null) artwork.copyRouteBounds(destination, routeGeometry, origin, target);
            else {
                float[] selected = routeGeometry.bounds(null, Collections.emptyMap(), origin, target);
                destination.set(selected[0], selected[1], selected[2], selected[3]);
            }
            return;
        }
        if (!hasControlEndpoints()) {
            destination.set(-40, -40, 40, 40);
            return;
        }
        List<String> controls = new ArrayList<>(controlVias);
        controls.add(controlOrigin);
        controls.add(controlTarget);
        float left = Float.POSITIVE_INFINITY;
        float top = Float.POSITIVE_INFINITY;
        float right = Float.NEGATIVE_INFINITY;
        float bottom = Float.NEGATIVE_INFINITY;
        RectF details = new RectF();
        for (String id : controls) {
            Place place = map.place(id);
            if (place == null) continue;
            if (artwork != null) artwork.copyStationBounds(id, details);
            else details.set(place.x(), place.y(), place.x(), place.y());
            left = Math.min(left, details.left);
            top = Math.min(top, details.top);
            right = Math.max(right, details.right);
            bottom = Math.max(bottom, details.bottom);
        }
        destination.set(left, top, right, bottom);
    }

    private RectF worldBounds() {
        return mapBounds;
    }

    private void updateBounds() {
        if (routeOnly) {
            copyRouteBounds(mapBounds);
            return;
        }
        if (artwork != null) {
            artwork.copyBounds(mapBounds);
            return;
        }
        float minX = Float.POSITIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        for (Place place : map.places()) {
            minX = Math.min(minX, place.x());
            minY = Math.min(minY, place.y());
            maxX = Math.max(maxX, place.x());
            maxY = Math.max(maxY, place.y());
        }
        if (map.places().isEmpty()) mapBounds.set(-40, -40, 40, 40);
        else mapBounds.set(minX, minY, maxX, maxY);
    }

    private float scale() {
        return fitScale(worldBounds()) * zoom;
    }

    private float fitScale(RectF bounds) {
        float width = Math.max(1, getWidth() - dp(90));
        float height = Math.max(1, getHeight() - dp(100));
        float horizontal = width / Math.max(1, bounds.width());
        float vertical = height / Math.max(1, bounds.height());
        return Math.max(.000001f, Math.min(horizontal, vertical));
    }

    private PointF screen(Place place) {
        float scale = scale();
        return new PointF(getWidth() / 2f + (place.x() - centerX) * scale,
                getHeight() / 2f + (place.y() - centerY) * scale);
    }

    private boolean visible(PointF point, float margin) {
        return point != null && point.x >= -margin && point.x <= getWidth() + margin
                && point.y >= -margin && point.y <= getHeight() + margin;
    }

    private void zoomAt(float factor, float x, float y) {
        ensureViewport();
        float before = scale();
        float worldX = centerX + (x - getWidth() / 2f) / before;
        float worldY = centerY + (y - getHeight() / 2f) / before;
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom * factor));
        float after = scale();
        centerX = worldX - (x - getWidth() / 2f) / after;
        centerY = worldY - (y - getHeight() / 2f) / after;
        viewportChanged = true;
        routeViewportFit = false;
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        scaleDetector.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                ensureViewport();
                downX = lastX = event.getX();
                downY = lastY = event.getY();
                moved = false;
                multiTouch = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                multiTouch = true;
                moved = true;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (event.getPointerCount() == 1 && !multiTouch && !scaleDetector.isInProgress()) {
                    if (Math.hypot(event.getX() - downX, event.getY() - downY) > touchSlop) moved = true;
                    if (moved) {
                        float scale = scale();
                        centerX -= (event.getX() - lastX) / scale;
                        centerY -= (event.getY() - lastY) / scale;
                        viewportChanged = true;
                        routeViewportFit = false;
                        invalidate();
                    }
                }
                lastX = event.getX();
                lastY = event.getY();
                return true;
            case MotionEvent.ACTION_UP:
                if (!moved && !multiTouch) {
                    clickedPlaces = hitPlaces(event.getX(), event.getY());
                    if (!clickedPlaces.isEmpty()) performClick();
                    clickedPlaces = Collections.emptyList();
                }
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default:
                return true;
        }
    }

    private List<Place> hitPlaces(float x, float y) {
        float nearest = Float.POSITIVE_INFINITY;
        float nearestCenter = Float.POSITIVE_INFINITY;
        float scale = scale();
        Place closest = null;
        for (Place place : displayedPlaces()) {
            PointF point = screen(place);
            float distance = (float) Math.hypot(point.x - x, point.y - y);
            float radius = artwork == null ? 0 : artwork.stationRadius(place.id()) * scale;
            float outside = Math.max(0, distance - radius);
            if (outside <= dp(28) && (outside < nearest || outside == nearest && distance < nearestCenter)) {
                nearest = outside;
                nearestCenter = distance;
                closest = place;
            }
        }
        if (closest == null) return Collections.emptyList();
        List<Place> choices = new ArrayList<>();
        for (Place place : displayedPlaces()) {
            if (Math.hypot(place.x() - closest.x(), place.y() - closest.y()) <= 2f) choices.add(place);
        }
        return choices;
    }

    private String placeChoiceLabel(Place place) {
        LinkedHashSet<String> neighbors = new LinkedHashSet<>();
        for (Link link : map.links()) {
            String other = place.id().equals(link.from()) ? link.to()
                    : place.id().equals(link.to()) ? link.from() : null;
            if (other != null && (!routeOnly || routeGeometry.uniquePlaces.contains(map.place(other)))) {
                neighbors.add(map.placeLabel(other));
            }
        }
        return map.placeLabel(place.id()) + (neighbors.isEmpty() ? "" : " · " + String.join(" / ", neighbors));
    }

    private void showPlaceChoices(List<Place> choices) {
        if (choices.isEmpty()) return;
        String[] labels = new String[choices.size()];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = "第 " + (i + 1) + " 个 · " + placeChoiceLabel(choices.get(i));
        }
        new AlertDialog.Builder(getContext()).setTitle("选择地点").setItems(labels,
                (dialog, which) -> onPlaceClick.accept(choices.get(which).id()))
                .setNegativeButton("取消", null).show();
    }

    @Override public boolean performClick() {
        super.performClick();
        if (onPlaceClick == null) return true;
        if (clickedPlaces.size() == 1) {
            onPlaceClick.accept(clickedPlaces.get(0).id());
        } else if (!clickedPlaces.isEmpty()) {
            showPlaceChoices(clickedPlaces);
        } else {
            // Keep repeated route positions available to screen-reader users in saved order.
            showPlaceChoices(routeOnly ? routeGeometry.places : map.places());
        }
        return true;
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setScrollable(true);
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, "放大示意图"));
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, "缩小示意图"));
        if (onPlaceClick != null && !displayedPlaces().isEmpty()) {
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, "选择地点"));
        }
    }

    @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
            zoomAt(action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? 1.5f : 1f / 1.5f,
                    getWidth() / 2f, getHeight() / 2f);
            announceForAccessibility(action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? "示意图已放大" : "示意图已缩小");
            return true;
        }
        return super.performAccessibilityAction(action, arguments);
    }

    private boolean hasRide() {
        return ride != null && route != null && ride.origin() >= 0 && ride.target() >= 0
                && ride.origin() < route.placeIds().size() && ride.target() < route.placeIds().size();
    }

    private String currentId() {
        return hasRide() && stationIndex >= 0 ? route.placeIds().get(stationIndex) : null;
    }

    private String nextId() {
        return hasRide() && stationIndex >= 0 && stationIndex != ride.target()
                ? route.placeIds().get(stationIndex + ride.direction().step()) : null;
    }

    private void updateDescription() {
        StringBuilder description = new StringBuilder(map.name());
        if (routeOnly) {
            description.append("，所选线路示意图，").append(routeGeometry.places.size())
                    .append(" 个地点位置，").append(routeGeometry.links.size()).append(" 段连接。");
            if (route == null) description.append("尚未选择线路。");
        } else {
            description.append("，线路图示意图，").append(map.places().size())
                    .append(" 个地点，").append(map.links().size()).append(" 条双向连接。");
        }
        if (artwork == null && !map.artworkId().isEmpty()) {
            description.append("原图资源不可用，已显示简化线路图。");
        }
        if (hasControlPlaces && !routeOnly) {
            description.append("选路标记：起点，")
                    .append(map.place(controlOrigin) == null ? "未选择" : map.placeLabel(controlOrigin))
                    .append("；终点，")
                    .append(map.place(controlTarget) == null ? "未选择" : map.placeLabel(controlTarget)).append("；");
            for (int i = 0; i < controlVias.size(); i++) {
                String id = controlVias.get(i);
                if (map.place(id) != null) description.append("途经 ").append(i + 1)
                        .append("，").append(map.placeLabel(id)).append("；");
            }
        }
        if (route != null) {
            description.append("线路站序：");
            for (int i = 0; i < route.placeIds().size(); i++) {
                String id = route.placeIds().get(i);
                description.append(i + 1).append("，").append(map.placeLabel(id));
                if (i == 0) description.append("，起点");
                if (i == route.placeIds().size() - 1) description.append("，终点");
                int via = controlViaIds().indexOf(id);
                if (via >= 0) description.append("，途经 ").append(via + 1);
                description.append("；");
            }
        }
        if (hasRide()) {
            description.append("本趟监测从第 ").append(ride.origin() + 1).append(" 个地点 ")
                    .append(map.placeLabel(route.placeIds().get(ride.origin()))).append(" 到第 ")
                    .append(ride.target() + 1).append(" 个地点 ").append(map.placeLabel(route.placeIds().get(ride.target())))
                    .append(ride.direction().step() > 0 ? "，沿站序前进。" : "，沿站序反向前进。");
            if (stationIndex < 0) description.append("当前站待确认。");
            else {
                description.append("估算当前在第 ").append(stationIndex + 1).append(" 个地点，")
                        .append(map.placeLabel(currentId())).append("。");
                if (nextId() != null) description.append("下一地点，").append(map.placeLabel(nextId())).append("。");
                else description.append("估算已到提醒终点。");
                description.append("已过 ").append(Math.abs(stationIndex - ride.origin())).append(" 站，共 ")
                        .append(ride.stopsBetween()).append(" 站。");
            }
            description.append("仅估算站点，不是 GPS 定位。");
        } else if (route == null && !routeOnly) {
            description.append("地点：");
            for (int i = 0; i < map.places().size(); i++) {
                description.append(i + 1).append("，").append(map.placeLabel(map.places().get(i).id())).append("；");
            }
        }
        description.append("双指缩放，单指平移。密集标签可放大查看。可使用放大、缩小的无障碍操作。");
        if (onPlaceClick != null && !displayedPlaces().isEmpty()) description.append("双击可从列表选择地点。");
        setContentDescription(description.toString());
    }

    private String ellipsize(String value, float maxWidth) {
        if (paint.measureText(value) <= maxWidth) return value;
        float available = Math.max(0, maxWidth - paint.measureText("…"));
        int count = paint.breakText(value, true, available, null);
        if (count > 0 && count < value.length() && Character.isHighSurrogate(value.charAt(count - 1))) count--;
        return value.substring(0, count) + "…";
    }

    private float dp(float value) {
        return density * value;
    }
}
