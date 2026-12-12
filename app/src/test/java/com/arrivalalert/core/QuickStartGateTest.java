package com.arrivalalert.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class QuickStartGateTest {
    @Test
    public void checksOnceOnColdOpenAndAgainAfterBackgrounding() {
        QuickStartGate gate = new QuickStartGate();
        assertTrue(gate.consumeCheck());
        assertFalse(gate.consumeCheck());
        gate.stopped(false);
        assertTrue(gate.consumeCheck());
        assertFalse(gate.consumeCheck());
    }

    @Test
    public void rotationRetainsTheConsumedCheck() {
        QuickStartGate gate = new QuickStartGate();
        assertTrue(gate.consumeCheck());
        gate.stopped(true);
        assertFalse(gate.consumeCheck());
        gate.stopped(false);
        gate.stopped(true);
        assertTrue(gate.consumeCheck());
    }

    @Test
    public void permissionDialogReturningWithoutAStopDoesNotRecheck() {
        QuickStartGate gate = new QuickStartGate();
        assertTrue(gate.consumeCheck());
        gate.openingSystemScreen();
        assertFalse(gate.consumeCheck());
        assertFalse(gate.consumeCheck());
        gate.stopped(false);
        assertTrue(gate.consumeCheck());
    }

    @Test
    public void settingsReturningAfterAStopOrRotationDoesNotRecheck() {
        QuickStartGate gate = new QuickStartGate();
        assertTrue(gate.consumeCheck());
        gate.openingSystemScreen();
        gate.stopped(false);
        gate.stopped(true);
        assertFalse(gate.consumeCheck());
        gate.stopped(false);
        assertTrue(gate.consumeCheck());
    }

    @Test
    public void notificationOpenSkipsThatVisitButNotTheNext() {
        QuickStartGate gate = new QuickStartGate();
        gate.skipOpening();
        assertFalse(gate.consumeCheck());
        gate.stopped(false);
        gate.skipOpening();
        assertFalse(gate.consumeCheck());
        gate.stopped(false);
        assertTrue(gate.consumeCheck());
    }
}
