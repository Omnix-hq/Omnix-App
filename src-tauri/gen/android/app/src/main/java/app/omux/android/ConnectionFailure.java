package app.omux.android;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

/** A failed connection is not proof that the computer revoked this phone. */
enum ConnectionFailure {
    UNREACHABLE, TIMEOUT, REFUSED, SECURE_CHANNEL, AUTHENTICATION, DEVICE_KEY, WORKSPACES, INVITATION, CONFIRMATION;

    static ConnectionFailure classify(Stage stage, Exception error, boolean invitation, boolean codeShown) {
        if (stage == Stage.DEVICE_KEY) return DEVICE_KEY;
        if (stage == Stage.WORKSPACES) return WORKSPACES;
        if (invitation) return codeShown ? CONFIRMATION : INVITATION;
        if (error instanceof SocketTimeoutException) return TIMEOUT;
        if (stage == Stage.AUTHENTICATION) return AUTHENTICATION;
        if (stage == Stage.SECURE_CHANNEL) return SECURE_CHANNEL;
        if (error instanceof UnknownHostException || error instanceof NoRouteToHostException) return UNREACHABLE;
        if (stage == Stage.SOCKET && error instanceof ConnectException) return REFUSED;
        return UNREACHABLE;
    }

    enum Stage { ROUTE, DEVICE_KEY, SOCKET, SECURE_CHANNEL, AUTHENTICATION, WORKSPACES }

    String message(boolean tailscale) {
        return switch (this) {
            case REFUSED -> "This saved connection may be out of date. Open Mobile Access in Omux. If you restarted Omux or switched apps, create an invitation and pair again.";
            case UNREACHABLE -> tailscale
                    ? "Can’t reach this computer over Tailscale. Check that both devices are on the same tailnet and try again."
                    : "Can’t reach this computer on the local network. Check Wi-Fi and try again.";
            case TIMEOUT -> "The computer didn’t respond in time. Check that it’s awake and Mobile Access is on, then retry.";
            case SECURE_CHANNEL -> "Couldn’t establish a secure connection. Check Mobile Access and pair again if the saved connection has changed.";
            case AUTHENTICATION -> "Couldn’t verify this pairing. Unlock the computer and check Paired Phones. If this phone is missing, pair again.";
            case DEVICE_KEY -> "Omux couldn’t use this phone’s pairing key. Unlock your phone and retry.";
            case WORKSPACES -> "Your pairing worked, but workspaces didn’t load. Tap the computer to retry.";
            case INVITATION -> "Check your network and use a fresh invitation from Mobile Access. Invitations expire after two minutes.";
            case CONFIRMATION -> "Pairing didn’t finish. Create a new invitation in Mobile Access and try again.";
        };
    }
}
