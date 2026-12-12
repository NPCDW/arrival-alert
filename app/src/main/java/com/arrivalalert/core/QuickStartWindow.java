package com.arrivalalert.core;

/** An immutable daily window, including its start minute and excluding its end minute. */
public final class QuickStartWindow {
    private final String id;
    private final String routeId;
    private final int startMinute;
    private final int endMinute;
    private final boolean enabled;

    /** Legacy unbound window, retained only so it can be assigned to a route. */
    public QuickStartWindow(String id, int startMinute, int endMinute, boolean enabled) {
        this(id, startMinute, endMinute, enabled, null);
    }

    public QuickStartWindow(String id, String routeId, int startMinute, int endMinute, boolean enabled) {
        this(id, startMinute, endMinute, enabled, checkedId(routeId, "线路 ID"));
    }

    private QuickStartWindow(String id, int startMinute, int endMinute, boolean enabled, String routeId) {
        this.id = checkedId(id, "时间段 ID");
        this.routeId = routeId;
        if (startMinute < 0 || startMinute >= 1440 || endMinute < 0 || endMinute >= 1440) {
            throw new IllegalArgumentException("时间段的起止分钟必须在 0 到 1439 之间");
        }
        if (startMinute == endMinute) {
            throw new IllegalArgumentException("时间段的开始和结束不能相同");
        }
        this.startMinute = startMinute;
        this.endMinute = endMinute;
        this.enabled = enabled;
    }

    public String id() {
        return id;
    }

    /** Null only for a saved window created before route binding was introduced. */
    public String routeId() {
        return routeId;
    }

    public int startMinute() {
        return startMinute;
    }

    public int endMinute() {
        return endMinute;
    }

    public boolean enabled() {
        return enabled;
    }

    /** Disabled windows and minutes outside a single day never match. */
    public boolean contains(int minuteOfDay) {
        if (!enabled || minuteOfDay < 0 || minuteOfDay >= 1440) return false;
        return startMinute < endMinute
                ? minuteOfDay >= startMinute && minuteOfDay < endMinute
                : minuteOfDay >= startMinute || minuteOfDay < endMinute;
    }

    public QuickStartWindow withEnabled(boolean enabled) {
        return new QuickStartWindow(id, startMinute, endMinute, enabled, routeId);
    }

    private static String checkedId(String value, String label) {
        if (value == null) throw new IllegalArgumentException(label + "不能为空");
        int start = 0;
        int end = value.length();
        while (start < end && isSpace(value.charAt(start))) start++;
        while (end > start && isSpace(value.charAt(end - 1))) end--;
        if (start == end) throw new IllegalArgumentException(label + "不能为空");
        return value.substring(start, end);
    }

    private static boolean isSpace(char value) {
        return Character.isWhitespace(value) || Character.isSpaceChar(value);
    }
}
