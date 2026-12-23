package app.omux.android;

import java.util.Objects;

final class PhoneApprovalSession {
    static final long IDLE_LIMIT_MS = 5 * 60_000L;
    private Object connection;
    private String grant;
    private long lastUsed;

    synchronized void unlock(Object connection, String grant, long now) {
        this.connection = connection;
        this.grant = grant;
        lastUsed = now;
    }

    synchronized boolean isUnlocked(Object connection, String grant, long now) {
        return this.connection != null && this.connection == connection
                && Objects.equals(this.grant, grant) && now >= lastUsed && now - lastUsed < IDLE_LIMIT_MS;
    }

    synchronized boolean use(Object connection, String grant, long now) {
        if (!isUnlocked(connection, grant, now)) return false;
        lastUsed = now;
        return true;
    }

    synchronized void lock() {
        connection = null;
        grant = null;
        lastUsed = 0;
    }
}
