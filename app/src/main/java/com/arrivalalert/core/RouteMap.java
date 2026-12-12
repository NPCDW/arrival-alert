package com.arrivalalert.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** An immutable undirected map whose places and links keep stable IDs and stored order. */
public final class RouteMap {
    public static final int MIN_PLACES = 2;
    public static final int MAX_PLACES = 500;
    public static final int MAX_LINKS = 2_000;
    public static final int MAX_NAME_LENGTH = MetroLine.MAX_NAME_LENGTH;

    public static final class Place {
        private final String id;
        private final String name;
        private final float x;
        private final float y;

        /** Null or blank place names are stored as empty strings. */
        public Place(String id, String name, float x, float y) {
            this.id = checkedId(id, "地点 ID");
            this.name = checkedName(name);
            if (!Float.isFinite(x) || !Float.isFinite(y)) {
                throw new IllegalArgumentException("地点坐标必须是有限数值");
            }
            this.x = x;
            this.y = y;
        }

        public String id() {
            return id;
        }

        public String name() {
            return name;
        }

        public float x() {
            return x;
        }

        public float y() {
            return y;
        }
    }

    public static final class Link {
        private final String id;
        private final String from;
        private final String to;

        public Link(String id, String from, String to) {
            this.id = checkedId(id, "连接 ID");
            this.from = checkedId(from, "连接起点 ID");
            this.to = checkedId(to, "连接终点 ID");
            if (this.from.equals(this.to)) {
                throw new IllegalArgumentException("连接的两端不能是同一地点");
            }
        }

        public String id() {
            return id;
        }

        public String from() {
            return from;
        }

        public String to() {
            return to;
        }
    }

    private final String id;
    private final String name;
    private final String artworkId;
    private final List<Place> places;
    private final List<Link> links;
    private final Map<String, Place> placesById;
    private final Map<String, Link> linksById;

    public RouteMap(String id, String name, List<Place> places, List<Link> links) {
        this(id, name, places, links, "");
    }

    /** An optional artwork ID selects a bundled background; custom maps use an empty ID. */
    public RouteMap(String id, String name, List<Place> places, List<Link> links, String artworkId) {
        this.id = checkedId(id, "线路图 ID");
        this.name = requiredName(name, "线路图名称");
        this.artworkId = artworkId == null ? "" : artworkId;
        if (places == null || places.size() < MIN_PLACES || places.size() > MAX_PLACES) {
            throw new IllegalArgumentException("线路图必须包含 2 到 500 个地点");
        }
        if (links == null || links.size() > MAX_LINKS) {
            throw new IllegalArgumentException("线路图必须包含 0 到 2000 条连接");
        }

        List<Place> placeCopy = new ArrayList<>(places.size());
        Map<String, Place> placeIndex = new HashMap<>();
        for (Place place : places) {
            if (place == null) {
                throw new IllegalArgumentException("地点不能为空");
            }
            if (placeIndex.put(place.id(), place) != null) {
                throw new IllegalArgumentException("地点 ID 不能重复：" + place.id());
            }
            placeCopy.add(place);
        }

        List<Link> linkCopy = new ArrayList<>(links.size());
        Map<String, Link> linkIndex = new HashMap<>();
        Map<String, Set<String>> neighbors = new HashMap<>();
        for (Link link : links) {
            if (link == null) {
                throw new IllegalArgumentException("连接不能为空");
            }
            if (linkIndex.put(link.id(), link) != null) {
                throw new IllegalArgumentException("连接 ID 不能重复：" + link.id());
            }
            if (!placeIndex.containsKey(link.from()) || !placeIndex.containsKey(link.to())) {
                throw new IllegalArgumentException("连接引用了不存在的地点：" + link.id());
            }
            if (!neighbors.computeIfAbsent(link.from(), ignored -> new HashSet<>()).add(link.to())) {
                throw new IllegalArgumentException("同一对地点之间不能重复连接：" + link.id());
            }
            neighbors.computeIfAbsent(link.to(), ignored -> new HashSet<>()).add(link.from());
            linkCopy.add(link);
        }
        this.places = Collections.unmodifiableList(placeCopy);
        this.links = Collections.unmodifiableList(linkCopy);
        this.placesById = Collections.unmodifiableMap(placeIndex);
        this.linksById = Collections.unmodifiableMap(linkIndex);
    }

    public String id() {
        return id;
    }

    public String name() {
        return name;
    }

    public String artworkId() {
        return artworkId;
    }

    public List<Place> places() {
        return places;
    }

    public List<Link> links() {
        return links;
    }

    public Place place(String id) {
        return placesById.get(id);
    }

    public Link link(String id) {
        return linksById.get(id);
    }

    /** Unnamed places use their one-based position in the map's stored place order. */
    public String placeLabel(String id) {
        Place place = requiredPlace(id);
        return place.name().isEmpty() ? "地点 " + (places.indexOf(place) + 1) : place.name();
    }

    public RouteMap withPlaceName(String id, String name) {
        Place place = requiredPlace(id);
        List<Place> updated = new ArrayList<>(places);
        updated.set(places.indexOf(place), new Place(place.id(), name, place.x(), place.y()));
        return new RouteMap(this.id, this.name, updated, links, artworkId);
    }

    private Place requiredPlace(String id) {
        Place place = place(id);
        if (place == null) {
            throw new IllegalArgumentException("地点不存在：" + id);
        }
        return place;
    }

    static String checkedId(String value, String label) {
        String id = stripSpaces(value);
        if (id.isEmpty()) {
            throw new IllegalArgumentException(label + "不能为空");
        }
        return id;
    }

    static String requiredName(String value, String label) {
        String name = checkedName(value);
        if (name.isEmpty()) {
            throw new IllegalArgumentException(label + "不能为空");
        }
        return name;
    }

    private static String checkedName(String value) {
        String name = stripSpaces(value);
        if (name.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("名称不能超过 48 个字符");
        }
        return name;
    }

    private static String stripSpaces(String value) {
        if (value == null) {
            return "";
        }
        int start = 0;
        int end = value.length();
        while (start < end && isSpace(value.charAt(start))) {
            start++;
        }
        while (end > start && isSpace(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    private static boolean isSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }
}
