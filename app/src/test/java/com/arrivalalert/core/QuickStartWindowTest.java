package com.arrivalalert.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class QuickStartWindowTest {
    @Test
    public void exposesValuesAndNormalizesIdLikeOtherCoreModels() {
        QuickStartWindow window = new QuickStartWindow(" \u3000commute\u00a0 ", " \u3000route-home\u00a0 ", 480, 600, true);
        assertEquals("commute", window.id());
        assertEquals("route-home", window.routeId());
        assertEquals(480, window.startMinute());
        assertEquals(600, window.endMinute());
        assertTrue(window.enabled());
    }

    @Test
    public void daytimeWindowIncludesStartAndExcludesEnd() {
        QuickStartWindow window = new QuickStartWindow("morning", "route-home", 480, 600, true);
        for (int minute = 0; minute < 1440; minute++) {
            assertEquals("minute " + minute, minute >= 480 && minute < 600, window.contains(minute));
        }
    }

    @Test
    public void overnightWindowMatchesBothSidesOfMidnight() {
        QuickStartWindow window = new QuickStartWindow("night", "route-home", 1380, 90, true);
        for (int minute = 0; minute < 1440; minute++) {
            assertEquals("minute " + minute, minute >= 1380 || minute < 90, window.contains(minute));
        }
    }

    @Test
    public void dayEdgesAndOneMinuteWindowsKeepEndExclusive() {
        QuickStartWindow firstMinute = new QuickStartWindow("first", "route-home", 0, 1, true);
        QuickStartWindow lastMinute = new QuickStartWindow("last", "route-home", 1439, 0, true);
        QuickStartWindow almostDay = new QuickStartWindow("almost-day", "route-home", 0, 1439, true);
        for (int minute = 0; minute < 1440; minute++) {
            assertEquals(minute == 0, firstMinute.contains(minute));
            assertEquals(minute == 1439, lastMinute.contains(minute));
            assertEquals(minute < 1439, almostDay.contains(minute));
        }
    }

    @Test
    public void changingEnabledPreservesValuesAndNeverMutatesOriginal() {
        for (QuickStartWindow original : new QuickStartWindow[] {
                new QuickStartWindow("day", "route-home", 480, 600, true),
                new QuickStartWindow("night", "route-home", 1380, 90, true)}) {
            QuickStartWindow disabled = original.withEnabled(false);
            QuickStartWindow enabledAgain = disabled.withEnabled(true);
            assertEquals(original.id(), disabled.id());
            assertEquals(original.routeId(), disabled.routeId());
            assertEquals(original.routeId(), enabledAgain.routeId());
            assertEquals(original.startMinute(), disabled.startMinute());
            assertEquals(original.endMinute(), disabled.endMinute());
            assertFalse(disabled.enabled());
            assertTrue(original.enabled());
            assertTrue(enabledAgain.enabled());
            for (int minute = 0; minute < 1440; minute++) {
                assertFalse(disabled.contains(minute));
                assertEquals(original.contains(minute), enabledAgain.contains(minute));
            }
        }
    }

    @Test
    public void rejectsMissingIdsOutOfRangeEndpointsAndEqualEndpointsEvenWhenDisabled() {
        for (String id : new String[] {null, "", " \t\n", "\u3000\u00a0\u2003"}) {
            assertThrows(IllegalArgumentException.class, () -> new QuickStartWindow(id, "route-home", 0, 1, true));
            assertThrows(IllegalArgumentException.class, () -> new QuickStartWindow("window", id, 0, 1, true));
        }
        for (int minute : new int[] {Integer.MIN_VALUE, -1, 1440, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> new QuickStartWindow("id", "route-home", minute, 1, true));
            assertThrows(IllegalArgumentException.class, () -> new QuickStartWindow("id", "route-home", 0, minute, false));
        }
        for (int minute : new int[] {0, 480, 1439}) {
            for (boolean enabled : new boolean[] {true, false}) {
                assertThrows(IllegalArgumentException.class,
                        () -> new QuickStartWindow("id", "route-home", minute, minute, enabled));
            }
        }
    }

    @Test
    public void minutesOutsideADayNeverMatchOrWrapAround() {
        for (QuickStartWindow window : new QuickStartWindow[] {
                new QuickStartWindow("day", "route-home", 0, 1439, true),
                new QuickStartWindow("night", "route-home", 1439, 1, true),
                new QuickStartWindow("disabled", "route-home", 1439, 1, false)}) {
            for (int minute : new int[] {Integer.MIN_VALUE, -1, 1440, Integer.MAX_VALUE}) {
                assertFalse(window.contains(minute));
            }
        }
    }
}
