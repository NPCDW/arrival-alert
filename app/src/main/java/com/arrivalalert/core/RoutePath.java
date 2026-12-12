package com.arrivalalert.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** A saved walk with explicit place occurrences and the links joining consecutive occurrences. */
public final class RoutePath {
    public static final int MIN_PLACES = MetroLine.MIN_STATIONS;
    public static final int MAX_PLACES = MetroLine.MAX_STATIONS;
    public static final int MAX_NAME_LENGTH = MetroLine.MAX_NAME_LENGTH;

    private final String id;
    private final String name;
    private final String mapId;
    private final List<String> placeIds;
    private final List<String> linkIds;
    private final List<String> viaIds;

    /** Map references and link endpoints are checked when projecting the path with toLine. */
    public RoutePath(String id, String name, String mapId, List<String> placeIds,
            List<String> linkIds, List<String> viaIds) {
        this.id = RouteMap.checkedId(id, "线路 ID");
        this.name = RouteMap.requiredName(name, "线路名称");
        this.mapId = RouteMap.checkedId(mapId, "来源线路图 ID");
        if (placeIds == null || placeIds.size() < MIN_PLACES || placeIds.size() > MAX_PLACES) {
            throw new IllegalArgumentException("线路必须包含 2 到 80 个地点位置");
        }
        if (linkIds == null || linkIds.size() != placeIds.size() - 1) {
            throw new IllegalArgumentException("线路连接数必须比地点位置数少 1");
        }
        if (viaIds == null || viaIds.size() > placeIds.size()) {
            throw new IllegalArgumentException("途经点列表不能为空且不能多于线路地点位置数");
        }
        this.placeIds = checkedIds(placeIds, "线路地点 ID");
        this.linkIds = checkedIds(linkIds, "线路连接 ID");
        this.viaIds = checkedIds(viaIds, "途经点 ID");
        for (int i = 1; i < this.placeIds.size(); i++) {
            if (this.placeIds.get(i - 1).equals(this.placeIds.get(i))) {
                throw new IllegalArgumentException("线路中相邻位置不能是同一地点");
            }
        }

        int nextPosition = 0;
        for (String viaId : this.viaIds) {
            while (nextPosition < this.placeIds.size()
                    && !viaId.equals(this.placeIds.get(nextPosition))) {
                nextPosition++;
            }
            if (nextPosition == this.placeIds.size()) {
                throw new IllegalArgumentException("途经点必须按顺序出现在线路中：" + viaId);
            }
            nextPosition++;
        }
    }

    public String id() {
        return id;
    }

    public String name() {
        return name;
    }

    public String mapId() {
        return mapId;
    }

    public List<String> placeIds() {
        return placeIds;
    }

    public List<String> linkIds() {
        return linkIds;
    }

    public List<String> viaIds() {
        return viaIds;
    }

    /** Keeps repeated occurrences and optional place names in the exact saved order. */
    public MetroLine toLine(RouteMap map) {
        if (map == null || !mapId.equals(map.id())) {
            throw new IllegalArgumentException("线路的来源线路图不匹配");
        }
        List<String> stations = new ArrayList<>(placeIds.size());
        for (String placeId : placeIds) {
            RouteMap.Place place = map.place(placeId);
            if (place == null) {
                throw new IllegalArgumentException("线路引用了不存在的地点：" + placeId);
            }
            stations.add(place.name());
        }
        for (int i = 0; i < linkIds.size(); i++) {
            RouteMap.Link link = map.link(linkIds.get(i));
            if (link == null) {
                throw new IllegalArgumentException("线路引用了不存在的连接：" + linkIds.get(i));
            }
            String from = placeIds.get(i);
            String to = placeIds.get(i + 1);
            if (!(link.from().equals(from) && link.to().equals(to))
                    && !(link.from().equals(to) && link.to().equals(from))) {
                throw new IllegalArgumentException("线路连接与相邻地点不连续：" + link.id());
            }
        }
        return new MetroLine(id, name, stations);
    }

    private static List<String> checkedIds(List<String> ids, String label) {
        List<String> copy = new ArrayList<>(ids.size());
        for (String id : ids) {
            copy.add(RouteMap.checkedId(id, label));
        }
        return Collections.unmodifiableList(copy);
    }
}
