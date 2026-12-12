package com.arrivalalert.core;

/** Keeps one automatic prompt check per foreground visit, including configuration changes. */
public final class QuickStartGate {
    private boolean pending = true;
    private boolean systemScreen;

    public boolean consumeCheck() {
        if (systemScreen) {
            systemScreen = false;
            pending = false;
            return false;
        }
        boolean check = pending;
        pending = false;
        return check;
    }

    public void stopped(boolean changingConfigurations) {
        if (!changingConfigurations && !systemScreen) pending = true;
    }

    public void openingSystemScreen() {
        systemScreen = true;
    }

    public void skipOpening() {
        pending = false;
    }
}
