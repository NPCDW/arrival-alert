package com.arrivalalert.core;

/** A ride over stored line occurrences, optionally retaining its immutable source map and path. */
public final class RidePlan {
    public enum Direction {
        FORWARD(1),
        REVERSE(-1);

        private final int step;

        Direction(int step) {
            this.step = step;
        }

        public int step() {
            return step;
        }
    }

    private final RouteMap map;
    private final RoutePath route;
    private final MetroLine line;
    private final int origin;
    private final Direction direction;
    private final int target;

    public RidePlan(MetroLine line, int origin, Direction direction, int target) {
        this(null, null, line, origin, direction, target);
    }

    public RidePlan(RouteMap map, RoutePath route, int origin, Direction direction, int target) {
        this(map, route, project(map, route), origin, direction, target);
    }

    private RidePlan(RouteMap map, RoutePath route, MetroLine line, int origin,
            Direction direction, int target) {
        if (line == null || direction == null) {
            throw new IllegalArgumentException("Line and direction are required");
        }
        if (origin < 0 || origin >= line.stationCount() || target < 0 || target >= line.stationCount()
                || (target - origin) * direction.step() <= 0) {
            throw new IllegalArgumentException("Target must be ahead of the origin in the ride direction");
        }
        if (line.stationName(target).isEmpty()) {
            throw new IllegalArgumentException("Target station must have a name");
        }
        this.map = map;
        this.route = route;
        this.line = line;
        this.origin = origin;
        this.direction = direction;
        this.target = target;
    }

    public RouteMap map() {
        return map;
    }

    public RoutePath route() {
        return route;
    }

    public MetroLine line() {
        return line;
    }

    public int origin() {
        return origin;
    }

    public int target() {
        return target;
    }

    public Direction direction() {
        return direction;
    }

    /** Counts stops after the origin, including the target. */
    public int stopsBetween() {
        return Math.abs(target - origin);
    }

    public int remainingStops(int stationIndex) {
        if (!containsStation(stationIndex)) {
            throw new IllegalArgumentException("Station is outside the ride");
        }
        return Math.abs(target - stationIndex);
    }

    /** Includes the origin and target. */
    public boolean containsStation(int stationIndex) {
        return stationIndex >= Math.min(origin, target) && stationIndex <= Math.max(origin, target);
    }

    private static MetroLine project(RouteMap map, RoutePath route) {
        if (map == null || route == null) {
            throw new IllegalArgumentException("线路图和线路不能为空");
        }
        return route.toLine(map);
    }
}
