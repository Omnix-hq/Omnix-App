package app.omux.android;

/** Main-thread retry budget. Only the saved route can be retried, never an invitation or an action. */
final class SavedReconnect {
    private static final long[] DELAYS_MS = {2_000, 6_000};
    private int attempts;
    private boolean waiting;

    void reset() {
        attempts = 0;
        waiting = false;
    }

    boolean waiting() { return waiting; }

    long afterFailure(ConnectionFailure failure, boolean sameSavedRoute) {
        waiting = sameSavedRoute && (failure == ConnectionFailure.UNREACHABLE
                || failure == ConnectionFailure.TIMEOUT);
        if (!waiting || attempts >= DELAYS_MS.length) return 0;
        return DELAYS_MS[attempts++];
    }
}
