package com.arrivalalert.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Finds each shortest segment in an undirected map, breaking ties by stored link order. */
public final class RoutePlanner {
    private RoutePlanner() {
    }

    /** Keeps a saved walk until its selection changes or the user explicitly replans it. */
    public static RoutePath resolve(RouteMap map, RoutePath saved, String id, String name,
            String originId, String targetId, List<String> viaIds, boolean regenerate) {
        if (!regenerate && map != null && saved != null && map.id().equals(saved.mapId())
                && saved.placeIds().get(0).equals(originId)
                && saved.placeIds().get(saved.placeIds().size() - 1).equals(targetId)
                && saved.viaIds().equals(viaIds)) {
            RoutePath preserved = new RoutePath(id, name, map.id(), saved.placeIds(), saved.linkIds(), viaIds);
            preserved.toLine(map);
            return preserved;
        }
        return find(map, id, name, originId, targetId, viaIds);
    }

    public static RoutePath find(RouteMap map, String id, String name, String originId,
            String targetId, List<String> viaIds) {
        if (map == null) {
            throw new IllegalArgumentException("请选择线路图");
        }
        String routeId = RouteMap.checkedId(id, "线路 ID");
        String routeName = RouteMap.requiredName(name, "线路名称");
        String origin = checkedPlace(map, originId);
        String target = checkedPlace(map, targetId);
        if (origin.equals(target)) {
            throw new IllegalArgumentException("起点和终点不能是同一地点");
        }
        if (viaIds == null) {
            throw new IllegalArgumentException("必须提供途经点列表，可以使用空列表");
        }
        if (viaIds.size() > RoutePath.MAX_PLACES - 2) {
            throw tooLong();
        }

        List<String> vias = new ArrayList<>(viaIds.size());
        List<String> controls = new ArrayList<>(viaIds.size() + 2);
        controls.add(origin);
        for (String viaId : viaIds) {
            String via = checkedPlace(map, viaId);
            vias.add(via);
            controls.add(via);
        }
        controls.add(target);
        for (int i = 1; i < controls.size(); i++) {
            if (controls.get(i - 1).equals(controls.get(i))) {
                throw new IllegalArgumentException("相邻的起点、途经点或终点不能是同一地点");
            }
        }

        Map<String, List<RouteMap.Link>> adjacency = new HashMap<>();
        for (RouteMap.Place place : map.places()) {
            adjacency.put(place.id(), new ArrayList<>());
        }
        for (RouteMap.Link link : map.links()) {
            adjacency.get(link.from()).add(link);
            adjacency.get(link.to()).add(link);
        }

        List<String> places = new ArrayList<>();
        List<String> links = new ArrayList<>();
        places.add(origin);
        for (int i = 1; i < controls.size(); i++) {
            appendSegment(map, adjacency, controls.get(i - 1), controls.get(i), places, links);
        }
        return new RoutePath(routeId, routeName, map.id(), places, links, vias);
    }

    private static void appendSegment(RouteMap map, Map<String, List<RouteMap.Link>> adjacency,
            String origin, String target, List<String> places, List<String> links) {
        ArrayDeque<String> queue = new ArrayDeque<>();
        Map<String, RouteMap.Link> previous = new HashMap<>();
        previous.put(origin, null);
        queue.addLast(origin);
        while (!queue.isEmpty() && !previous.containsKey(target)) {
            String current = queue.removeFirst();
            for (RouteMap.Link link : adjacency.get(current)) {
                String next = otherEnd(link, current);
                if (!previous.containsKey(next)) {
                    previous.put(next, link);
                    queue.addLast(next);
                }
            }
        }
        if (!previous.containsKey(target)) {
            throw new IllegalArgumentException("无法从“" + map.placeLabel(origin)
                    + "”到达“" + map.placeLabel(target) + "”，请检查地点之间的连接");
        }

        List<String> segmentPlaces = new ArrayList<>();
        List<String> segmentLinks = new ArrayList<>();
        String current = target;
        while (!current.equals(origin)) {
            RouteMap.Link link = previous.get(current);
            segmentPlaces.add(current);
            segmentLinks.add(link.id());
            current = otherEnd(link, current);
        }
        if (places.size() + segmentPlaces.size() > RoutePath.MAX_PLACES) {
            throw tooLong();
        }
        Collections.reverse(segmentPlaces);
        Collections.reverse(segmentLinks);
        // The segment origin already ends the accumulated path; all later revisits remain.
        places.addAll(segmentPlaces);
        links.addAll(segmentLinks);
    }

    private static String checkedPlace(RouteMap map, String id) {
        String placeId = RouteMap.checkedId(id, "地点 ID");
        if (map.place(placeId) == null) {
            throw new IllegalArgumentException("地点不存在：" + placeId);
        }
        return placeId;
    }

    private static String otherEnd(RouteMap.Link link, String placeId) {
        return link.from().equals(placeId) ? link.to() : link.from();
    }

    private static IllegalArgumentException tooLong() {
        return new IllegalArgumentException("线路超过 80 个地点位置，请减少途经点或缩短线路");
    }
}
