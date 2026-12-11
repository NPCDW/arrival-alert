package com.arrivalalert.core;

import static com.arrivalalert.core.RidePlan.Direction.FORWARD;
import static com.arrivalalert.core.RidePlan.Direction.REVERSE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public final class MetroLineRidePlanTest {
    @Test
    public void lineNormalizesOptionalNamesAndOwnsItsData() {
        List<String> stations = new ArrayList<>(Arrays.asList(" 起点 ", null, "\u3000", "终点"));
        MetroLine line = new MetroLine(" route-7 ", " 7 号线 ", stations);
        stations.set(0, "Changed");

        assertEquals("route-7", line.id());
        assertEquals("7 号线", line.name());
        assertEquals(4, line.stationCount());
        assertEquals(Arrays.asList("起点", "", "", "终点"), line.stations());
        assertEquals("起点", line.stationLabel(0));
        assertEquals("第 2 站", line.stationLabel(1));
        assertEquals("第 3 站", line.stationLabel(2));
        assertThrows(UnsupportedOperationException.class, () -> line.stations().clear());

        MetroLine renamed = line.withStationName(1, " 换乘站 ");
        assertEquals(Arrays.asList("起点", "换乘站", "", "终点"), renamed.stations());
        assertEquals("", line.stationName(1));
        assertEquals(line.id(), renamed.id());
        assertEquals(line.name(), renamed.name());
    }

    @Test
    public void lineEnforcesStationCountNameLengthsAndIndexBounds() {
        List<String> stations = Arrays.asList("", "B");
        MetroLine two = new MetroLine("id", "Line", stations);
        MetroLine max = new MetroLine("id", "Line", Collections.nCopies(80, ""));
        assertEquals(2, two.stationCount());
        assertEquals(80, max.stationCount());
        assertEquals("第 80 站", max.stationLabel(79));

        assertThrows(IllegalArgumentException.class, () -> new MetroLine("id", "Line", null));
        assertThrows(IllegalArgumentException.class,
                () -> new MetroLine("id", "Line", Collections.singletonList("A")));
        assertThrows(IllegalArgumentException.class,
                () -> new MetroLine("id", "Line", Collections.nCopies(81, "")));
        assertThrows(IllegalArgumentException.class, () -> new MetroLine("", "Line", stations));
        assertThrows(IllegalArgumentException.class, () -> new MetroLine("id", " ", stations));
        assertThrows(IndexOutOfBoundsException.class, () -> two.stationName(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> two.withStationName(two.stationCount(), "C"));

        String maxLengthName = "A".repeat(48);
        MetroLine longNames = new MetroLine("id", " " + maxLengthName + " ", Arrays.asList(maxLengthName, ""));
        assertEquals(maxLengthName, longNames.name());
        assertEquals(maxLengthName, longNames.stationName(0));
        String tooLong = maxLengthName + "A";
        assertThrows(IllegalArgumentException.class, () -> new MetroLine("id", tooLong, stations));
        assertThrows(IllegalArgumentException.class, () -> new MetroLine("id", "Line", Arrays.asList("", tooLong)));
        assertThrows(IllegalArgumentException.class, () -> two.withStationName(0, tooLong));
    }

    @Test
    public void stopCountsFollowStoredOrderInBothDirections() {
        MetroLine line = new MetroLine("id", "Line", Arrays.asList("X", "A", "", "A", "B", "Y"));
        RidePlan forward = new RidePlan(line, 1, FORWARD, 4);
        RidePlan reverse = new RidePlan(line, 4, REVERSE, 1);
        assertSame(line, forward.line());
        assertSame(line, reverse.line());
        assertEquals(1, forward.origin());
        assertEquals(4, forward.target());
        assertEquals(4, reverse.origin());
        assertEquals(1, reverse.target());
        assertSame(FORWARD, forward.direction());
        assertSame(REVERSE, reverse.direction());
        assertEquals(1, FORWARD.step());
        assertEquals(-1, REVERSE.step());
        assertEquals(3, forward.stopsBetween());
        assertEquals(3, reverse.stopsBetween());
        for (int index = 1; index <= 4; index++) {
            assertTrue(forward.containsStation(index));
            assertTrue(reverse.containsStation(index));
            assertEquals(4 - index, forward.remainingStops(index));
            assertEquals(index - 1, reverse.remainingStops(index));
        }
        for (int outside : new int[] {-1, 0, 5, 6}) {
            assertFalse(forward.containsStation(outside));
            assertFalse(reverse.containsStation(outside));
            assertThrows(IllegalArgumentException.class, () -> forward.remainingStops(outside));
            assertThrows(IllegalArgumentException.class, () -> reverse.remainingStops(outside));
        }
    }

    @Test
    public void targetMustBeNamedReachableAndDistinctFromOrigin() {
        MetroLine line = new MetroLine("id", "Line", Arrays.asList("A", "\u3000", "C"));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(line, 0, FORWARD, 1));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(line, 2, REVERSE, 1));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(line, 2, FORWARD, 0));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(line, 0, REVERSE, 2));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(line, 2, FORWARD, 2));
        assertEquals(1, new RidePlan(line, 1, FORWARD, 2).stopsBetween());
        assertEquals(1, new RidePlan(line, 1, REVERSE, 0).stopsBetween());
        assertEquals(1, new RidePlan(line.withStationName(1, "B"), 0, FORWARD, 1).target());
    }

    @Test
    public void rideRejectsMissingRouteDirectionAndOutOfBoundsStations() {
        MetroLine line = new MetroLine("id", "Line", Arrays.asList("A", "B"));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(null, 0, FORWARD, 1));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(line, 0, null, 1));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(line, -1, FORWARD, 1));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(line, 2, REVERSE, 0));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(line, 1, REVERSE, -1));
        assertThrows(IllegalArgumentException.class, () -> new RidePlan(line, 0, FORWARD, 2));
    }
}
