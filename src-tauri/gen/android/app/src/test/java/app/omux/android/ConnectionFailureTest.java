package app.omux.android;

import static app.omux.android.ConnectionFailure.*;
import static org.junit.Assert.*;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import org.junit.Test;

public class ConnectionFailureTest {
    @Test public void refusedSavedPortIsDifferentFromNetworkOrBridgeFailure() {
        var refused = new ConnectException();
        assertEquals(REFUSED, classify(Stage.SOCKET, refused, false, false));
        assertEquals(UNREACHABLE, classify(Stage.ROUTE, refused, false, false));
        assertTrue(UNREACHABLE.message(true).contains("Tailscale"));
        assertTrue(UNREACHABLE.message(false).contains("Wi-Fi"));
        assertEquals(TIMEOUT, classify(Stage.SOCKET, new SocketTimeoutException(), false, false));
        assertFalse(TIMEOUT.message(true).contains("pair again"));
    }

    @Test public void failuresAfterConnectingDescribeTheRightStage() {
        assertEquals(DEVICE_KEY, classify(Stage.DEVICE_KEY, new IOException(), false, false));
        assertEquals(SECURE_CHANNEL, classify(Stage.SECURE_CHANNEL, new EOFException(), false, false));
        assertEquals(AUTHENTICATION, classify(Stage.AUTHENTICATION, new EOFException(), false, false));
        assertEquals(WORKSPACES, classify(Stage.WORKSPACES, new SocketTimeoutException(), false, false));
    }

    @Test public void redeemedInvitationDoesNotRequireAnotherCodeForAListFailure() {
        var error = new EOFException();
        assertEquals(INVITATION, classify(Stage.SOCKET, error, true, false));
        assertEquals(CONFIRMATION, classify(Stage.AUTHENTICATION, error, true, true));
        assertEquals(WORKSPACES, classify(Stage.WORKSPACES, error, true, true));
    }

    @Test public void onlyTemporarySavedRouteFailuresScheduleBoundedRetries() {
        var reconnect = new SavedReconnect();
        assertEquals(0, reconnect.afterFailure(UNREACHABLE, false));
        assertFalse(reconnect.waiting());
        assertEquals(2000, reconnect.afterFailure(UNREACHABLE, true));
        assertEquals(6000, reconnect.afterFailure(TIMEOUT, true));
        assertEquals(0, reconnect.afterFailure(TIMEOUT, true));
        assertTrue(reconnect.waiting());
        reconnect.reset();
        assertFalse(reconnect.waiting());
        for (var failure : new ConnectionFailure[]{REFUSED, AUTHENTICATION, DEVICE_KEY, SECURE_CHANNEL,
                WORKSPACES, INVITATION, CONFIRMATION}) {
            assertEquals(0, reconnect.afterFailure(failure, true));
            assertFalse(reconnect.waiting());
        }
    }
}
