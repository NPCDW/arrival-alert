package com.arrivalalert.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** An ordered metro line. Indices are zero-based in stored order, regardless of ride direction. */
public final class MetroLine {
    public static final int MIN_STATIONS = 2;
    public static final int MAX_STATIONS = 80;
    public static final int MAX_NAME_LENGTH = 48;

    private final String id;
    private final String name;
    private final List<String> stations;

    /** Null or blank station names are stored as empty strings. */
    public MetroLine(String id, String name, List<String> stations) {
        this.id = stripSpaces(id);
        this.name = checkedName(name);
        if (this.id.isEmpty() || this.name.isEmpty()) {
            throw new IllegalArgumentException("Line ID and name are required");
        }
        if (stations == null || stations.size() < MIN_STATIONS || stations.size() > MAX_STATIONS) {
            throw new IllegalArgumentException("A line must have 2 to 80 stations");
        }

        List<String> stationCopy = new ArrayList<>(stations.size());
        for (String station : stations) {
            stationCopy.add(checkedName(station));
        }
        this.stations = Collections.unmodifiableList(stationCopy);
    }

    public String id() {
        return id;
    }

    public String name() {
        return name;
    }

    public List<String> stations() {
        return stations;
    }

    public int stationCount() {
        return stations.size();
    }

    public String stationName(int index) {
        return stations.get(index);
    }

    public String stationLabel(int index) {
        String station = stationName(index);
        return station.isEmpty() ? "第 " + (index + 1) + " 站" : station;
    }

    public MetroLine withStationName(int index, String station) {
        List<String> updated = new ArrayList<>(stations);
        updated.set(index, station);
        return new MetroLine(id, name, updated);
    }

    private static String checkedName(String name) {
        String trimmed = stripSpaces(name);
        if (trimmed.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("Names must be at most 48 characters");
        }
        return trimmed;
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
