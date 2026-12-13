package com.arrivalalert;

import com.arrivalalert.core.RidePlan;
import com.arrivalalert.core.RouteMap;
import com.arrivalalert.core.RoutePath;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class QuickStartChoices {
    private QuickStartChoices() {}

    static List<RidePlan> available(List<String> routeIds, List<RoutePath> routes, List<RouteMap> maps) {
        Map<String, RoutePath> routesById = new HashMap<>();
        for (RoutePath route : routes) routesById.put(route.id(), route);
        Map<String, RouteMap> mapsById = new HashMap<>();
        for (RouteMap map : maps) mapsById.put(map.id(), map);
        List<RidePlan> plans = new ArrayList<>();
        for (String id : routeIds) {
            RoutePath route = routesById.get(id);
            if (route == null) continue;
            RouteMap map = mapsById.get(route.mapId());
            if (map == null) continue;
            try {
                plans.add(new RidePlan(map, route, 0, RidePlan.Direction.FORWARD, route.placeIds().size() - 1));
            } catch (IllegalArgumentException ignored) {
                continue;
            }
        }
        return plans;
    }

    static int initialSelection(List<RidePlan> plans, String restoredRouteId) {
        if (plans.size() == 1) return 0;
        for (int index = 0; index < plans.size(); index++) {
            if (plans.get(index).route().id().equals(restoredRouteId)) return index;
        }
        return -1;
    }
}
