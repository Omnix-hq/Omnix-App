package app.omux.android;

import static org.junit.Assert.*;
import android.net.Uri;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import org.junit.Test;

public class ReviewMobileTest {
    @Test public void sessionPathsOnlyRepeatForDistinctDirectories() {
        assertEquals("/repo", ControlActivity.sessionPaths("/repo/", "/repo"));
        assertEquals("C:\\repo", ControlActivity.sessionPaths("C:\\repo\\", "C:\\repo"));
        assertEquals("/repo/\nIn /repo/src", ControlActivity.sessionPaths("/repo/", "/repo/src"));
    }

    @Test public void desktopReviewWaitIsScopedToApproval() {
        for (String op : new String[]{"input", "reply", "commandPermission", "attachmentStart", "pasteReceived"})
            assertEquals(120_000, TerminalClient.responseTimeout(op, 8000));
        for (String op : new String[]{"list", "screen", "attachmentChunk", "attachmentFinish", "previewOpen"})
            assertEquals(8000, TerminalClient.responseTimeout(op, 8000));
        assertEquals(125_000, TerminalClient.responseTimeout("redeem", 125_000));
    }

    @Test public void pairingRecoveryAndApprovalGuidance() {
        assertTrue(ConnectionFailure.REFUSED.message(true).contains("pair again"));
        assertTrue(ConnectionFailure.INVITATION.message(false).contains("two minutes"));
        assertTrue(ConnectionFailure.CONFIRMATION.message(false).contains("didn’t finish"));
        assertTrue(new TerminalClient.Rejected("Desktop approval denied or expired.").getMessage().contains("approval prompt on your unlocked Mac"));
        assertEquals("Other error", new TerminalClient.Rejected("Other error").getMessage());
    }

    @Test public void savedComputerKeepsLegacyLinksAndRemovesOldNames() {
        var context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().getTargetContext();
        String alias = "omux-reconnect-test";
        var store = new PairingStore(context, alias);
        try {
            assertTrue(store.save("legacy"));
            assertEquals("legacy", store.load());
            assertEquals("", store.computerName());
            assertTrue(store.save("current", "Studio Mac"));
            var restored = new PairingStore(context, alias);
            assertEquals("current", restored.load());
            assertEquals("Studio Mac", restored.computerName());
            assertFalse(context.getSharedPreferences(alias, 0).getString("computerName", "").contains("Studio Mac"));
            assertTrue(store.save("different", ""));
            assertEquals("", restored.computerName());
            assertTrue(store.save("current", "Studio Mac"));
        } finally {
            assertTrue(store.forget());
        }
        assertEquals("", store.load());
        assertEquals("", store.computerName());
    }

    @Test public void closedSavedPortSuggestsPairingAgainWithoutDeletingAnything() throws Exception {
        int port;
        try (var server = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            port = server.getLocalPort();
        }
        try (var client = new TerminalClient()) {
            try {
                client.connect(new Pairing("127.0.0.1", port, new byte[32], false));
                fail("Closed port accepted a connection");
            } catch (java.net.ConnectException expected) {
                assertEquals(ConnectionFailure.REFUSED, ConnectionFailure.classify(
                        client.stage(), expected, false, false));
            }
        }
    }

    @Test public void reviewRecoveryMatchesSelectedProvider() {
        String missing = "On your Mac open GitHub or Changes in this workspace and choose Share with phone.";
        for (String kind : new String[]{"GitHub", "Tasks", "Changes", "Decisions", "Initiatives"}) {
            String hint = ControlActivity.reviewError(kind, missing);
            assertTrue(hint.startsWith("No current " + kind + " snapshot"));
            assertTrue(hint.contains("first time"));
            assertTrue(hint.contains("previous share expires"));
            assertTrue(hint.contains("Refresh"));
        }
        assertTrue(ControlActivity.reviewError("GitHub", "Terminal unavailable")
                .contains("Desktop unavailable"));
        assertEquals("Other error", ControlActivity.reviewError("GitHub", "Other error"));
    }

    @Test public void failedReviewKeepsLastSuccessfulRefreshTimestamp() {
        long lastSuccessfulAt = 1_767_000_000_000L;
        String hint = ControlActivity.reviewError("GitHub", "Disconnected", lastSuccessfulAt);
        assertTrue(hint.contains("Desktop unavailable"));
        assertTrue(hint.contains("Last successful refresh: "
                + ControlActivity.reviewTimestamp(lastSuccessfulAt)));
        assertTrue(ControlActivity.reviewSuccess("/workspace", lastSuccessfulAt).contains("/workspace"));
    }

    @Test public void providerLinksStayOnTheirOwnService() {
        assertTrue(ControlActivity.allowedReviewLink("GitHub", Uri.parse("https://github.com/a/b/issues/12")));
        assertFalse(ControlActivity.allowedReviewLink("Slack", Uri.parse("https://team.slack.com/archives/abc/123")));
        assertFalse(ControlActivity.allowedReviewLink("Linear", Uri.parse("https://linear.app/team/issue/12")));
        for (String kind : new String[]{"Tasks", "Decisions", "Initiatives"}) {
            String url = "https://www.omni-x.co.in/" + kind.toLowerCase(java.util.Locale.ROOT)
                    + "?id=09d90f51-fc57-4a16-8410-f91c1aacf34d";
            assertTrue(ControlActivity.allowedReviewLink(kind, Uri.parse(url)));
            assertFalse(ControlActivity.allowedReviewLink(kind, Uri.parse(url + "&next=other")));
            assertFalse(ControlActivity.allowedReviewLink(kind, Uri.parse(url.replace(".in/", ".in.evil/"))));
        }
        for (String url : new String[]{"https://github.com/a/b/pull/12", "https://github.com.example.com/a/b/issues/12",
                "https://github.com@bad.com/a/b/issues/12", "http://github.com/a/b/issues/12", "file:///etc",
                "https://linear.app/team/issue/12"}) {
            assertFalse(ControlActivity.allowedReviewLink("GitHub", Uri.parse(url)));
        }
    }

    @Test public void deviceScreenExplainsCameraPhotoAndLinkPairing() {
        try (ActivityScenario<ControlActivity> scenario = ActivityScenario.launch(ControlActivity.class)) {
            for (String text : new String[]{"Scan QR code", "Choose QR from Photos", "Use a pairing link"}) {
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText(text))
                        .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                                androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
            }
        }
    }

    @Test public void longPatchRemainsPageable() {
        try (ActivityScenario<ControlActivity> scenario = ActivityScenario.launch(ControlActivity.class)) {
            scenario.onActivity(activity -> {
                LinearLayout body = new LinearLayout(activity);
                StringBuilder patch = new StringBuilder();
                for (int i = 0; i < 100; i++) patch.append("+added\n");
                patch.append("-removed");
                activity.renderPatch(body, patch.toString());
                LinearLayout page = (LinearLayout) body.getChildAt(0);
                LinearLayout controls = (LinearLayout) page.getChildAt(0);
                assertFalse(controls.getChildAt(0).isEnabled());
                controls.getChildAt(2).performClick();
                controls = (LinearLayout) page.getChildAt(0);
                assertEquals("101–101 / 101", ((TextView)controls.getChildAt(1)).getText().toString());
                assertFalse(controls.getChildAt(2).isEnabled());
                controls.getChildAt(0).performClick();
                assertFalse(((LinearLayout)page.getChildAt(0)).getChildAt(0).isEnabled());
            });
        }
    }
}
