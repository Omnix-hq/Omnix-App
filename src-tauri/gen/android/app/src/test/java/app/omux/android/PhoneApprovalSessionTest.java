package app.omux.android;

import org.junit.Test;
import static org.junit.Assert.*;

public class PhoneApprovalSessionTest {
    @Test public void verificationExpiresAfterFiveIdleMinutes() {
        var session = new PhoneApprovalSession();
        var connection = new Object();
        session.unlock(connection, "grant", 100);
        assertTrue(session.use(connection, "grant", 100 + PhoneApprovalSession.IDLE_LIMIT_MS - 1));
        assertTrue(session.isUnlocked(connection, "grant", 100 + PhoneApprovalSession.IDLE_LIMIT_MS));
        assertFalse(session.use(connection, "grant", 100 + 2 * PhoneApprovalSession.IDLE_LIMIT_MS - 1));
    }

    @Test public void aDifferentConnectionOrGrantCannotReuseVerification() {
        var session = new PhoneApprovalSession();
        var connection = new Object();
        session.unlock(connection, null, 100);
        assertFalse(session.isUnlocked(new Object(), null, 101));
        assertFalse(session.isUnlocked(connection, "new grant", 101));
        assertTrue(session.isUnlocked(connection, null, 101));
        session.lock();
        assertFalse(session.isUnlocked(connection, null, 101));
    }
}
