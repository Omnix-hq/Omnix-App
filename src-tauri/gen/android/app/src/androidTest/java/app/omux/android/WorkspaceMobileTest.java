package app.omux.android;

import static org.junit.Assert.*;

import android.view.View;
import android.widget.HorizontalScrollView;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.qrcode.QRCodeWriter;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class WorkspaceMobileTest {
    @Test public void reviewMatchesOnlyCurrentScreenAndKeepsIndentation() throws Exception {
        var session = new JSONObject().put("canApproveCodexPermission", true).put("attentionID", "request")
                .put("commandPermissionReview", new JSONObject().put("token", "receipt"));
        var lines = new JSONArray().put("Would you like to run the following command?")
                .put("  $ git status &&").put("    npm test").put("").put("› 1. Yes, proceed (y)");
        var snapshot = new JSONObject().put("session", session).put("lines", lines);
        var frame = TerminalFrame.decode(snapshot);
        assertEquals("receipt", frame.reviewToken());
        assertEquals("git status &&\n    npm test", frame.command());
        snapshot.put("scrollback", lines).put("lines", new JSONArray().put("idle"));
        assertEquals("", TerminalFrame.decode(snapshot).command());
        session.put("canApproveCodexPermission", false);
        assertEquals("", TerminalFrame.decode(snapshot.put("lines", lines)).command());
    }

    @Test public void resolvingPhoneAlertsPreservesOtherComputersAndHistory() {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String owner = java.util.UUID.randomUUID().toString();
        var request = new TerminalClient.Terminal("shell", "Pane", "", "", "", 1, true, "blocked", "request",
                false, "question", false, false, false, null, "workspace", "Local", 1);
        var done = new TerminalClient.Terminal("shell", "Pane", "", "", "", 1, true, "done", "finished",
                false, "", false, false, false, null, "workspace", "Local", 1);
        assertNull(TerminalNotifications.fromTerminal("mac", done));
        var event = TerminalNotifications.fromTerminal("mac", request);
        try {
            assertTrue(TerminalNotifications.remember(context, owner, java.util.List.of(event)));
            assertFalse(TerminalNotifications.remember(context, owner, java.util.List.of(event)));
            assertFalse(TerminalNotifications.reconcile(context, owner, "pc", java.util.List.of()));
            assertFalse(TerminalNotifications.reconcile(context, owner, "mac", java.util.List.of(request)));
            assertTrue(TerminalNotifications.reconcile(context, owner, "mac", java.util.List.of(done)));
            assertFalse(TerminalNotifications.remember(context, owner, java.util.List.of(event)));
            assertTrue(TerminalNotifications.history(context, owner).get(0).read());
        } finally {
            TerminalNotifications.clear(context, owner);
        }
    }

    @Test public void terminalPathsKeepReadableContrast() {
        for (int paper : new int[]{0xff141517, 0xffffffff, 0xff777777}) {
            int result = TerminalFrame.readable(0xff252627, paper);
            assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(result, paper) >= 4.5);
        }
        assertEquals(0xffb8dfff, TerminalFrame.readable(0xffb8dfff, 0xff141517));
    }

    @Test public void windowsReceiptsRecognizeDrivePaths() {
        assertTrue(SentFiles.windows("D:\\work\\agent's image.png"));
        assertFalse(SentFiles.windows("D:relative"));
        assertFalse(SentFiles.windows("/tmp/clip.mov"));
    }

    @Test public void pairedWindowsHost() throws Exception {
        String link = InstrumentationRegistry.getArguments().getString("windowsPairing");
        org.junit.Assume.assumeNotNull(link);
        try (TerminalClient client = new TerminalClient()) {
            client.connect(Pairing.parse(link));
            var terminal = client.sessions().get(0);
            assertEquals("Demo", terminal.title());
            assertEquals("Windows terminal", client.screen(terminal.id()).text());
            String grant = client.trustedSession();
            client.send(terminal.id(), "demo", null, grant);
            var receipt = client.upload(terminal.id(), "photo.jpg", "", "keepBoth", false, grant,
                    new java.io.ByteArrayInputStream(new byte[]{1,2,3}), 64, bytes -> {});
            assertTrue(receipt.path().endsWith("photo.jpg"));
            client.pasteReceived(terminal.id(), receipt.path(), grant);
            for (int i = 0; i < 20 && client.previewPorts().isEmpty(); i++) Thread.sleep(75);
            int port = client.previewPorts().get(0);
            client.openPreview(port);
            client.previewOutput().write("GET / HTTP/1.0\r\nHost: localhost\r\nConnection: close\r\n\r\n"
                    .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            client.previewOutput().flush();
            var reader = new java.io.BufferedReader(new java.io.InputStreamReader(client.previewInput()));
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) { }
            char[] body = new char[18];
            int count = 0;
            while (count < body.length) {
                int read = reader.read(body, count, body.length - count);
                if (read < 0) break;
                count += read;
            }
            assertEquals("Windows preview OK", new String(body));
        }
    }

    @Test public void sentFilesUseConfirmedPathsAndStayScoped() {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        var prefs = context.getSharedPreferences("test-receipts", 0);
        prefs.edit().clear().commit();
        var first = new SentFiles(prefs, "me", "mac");
        var other = new SentFiles(prefs, "me", "other");
        first.add("/tmp/agent's file (1).png", false);
        first.add("partial.png", false);
        first.add("/tmp/unsafe\rinput", true);
        assertTrue(other.entries().isEmpty());
        assertTrue(new SentFiles(prefs, "different", "mac").entries().isEmpty());
        var restored = new SentFiles(prefs, "me", "mac").entries();
        assertEquals(1, restored.size());
        assertEquals("'/tmp/agent'\\''s file (1).png' ", restored.get(0).quotedPath());
        first.add("/tmp/agent's file (1).png", false);
        assertEquals(1, first.entries().size());
        other.add("/tmp/photo.png", true);
        first.clear();
        assertTrue(first.entries().isEmpty());
        assertTrue(other.entries().get(0).temporary());
        assertTrue(new SentFiles.Entry("/tmp/photo.png", 1, true).expired());
        other.clear();
    }

    private static void layout(View view) {
        view.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, 720, 800);
    }

    @Test public void readingAndJumpSurviveOutputReplacement() {
        var runner = InstrumentationRegistry.getInstrumentation();
        runner.runOnMainSync(() -> {
            var context = runner.getTargetContext();
            var scroll = new TerminalScrollView(context);
            var horizontal = new HorizontalScrollView(context);
            var output = new TerminalScrollView.Output(context);
            horizontal.addView(output);
            scroll.addView(horizontal);
            scroll.beforeFrame(true);
            output.setText("line\n".repeat(150));
            layout(scroll);
            assertTrue(scroll.getScrollY() > 1000);
            assertFalse(scroll.canScrollVertically(1));
            scroll.scrollTo(0, 515);
            scroll.beforeFrame(true);
            output.setText("new line\n".repeat(180));
            layout(scroll);
            assertEquals(515, scroll.getScrollY());
            scroll.latest();
            output.setText("more\n".repeat(200));
            layout(scroll);
            assertFalse(scroll.canScrollVertically(1));
            assertTrue(scroll.getScrollY() > 1000);
        });
    }

    private static void drag(TerminalScrollView scroll, long start, int action, float x, float y, int fingers) {
        var properties = new android.view.MotionEvent.PointerProperties[fingers];
        var coords = new android.view.MotionEvent.PointerCoords[fingers];
        for (int i = 0; i < fingers; i++) {
            properties[i] = new android.view.MotionEvent.PointerProperties();
            properties[i].id = i;
            properties[i].toolType = android.view.MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new android.view.MotionEvent.PointerCoords();
            coords[i].x = x + i * 90;
            coords[i].y = y;
            coords[i].pressure = 1;
        }
        var event = android.view.MotionEvent.obtain(start, android.os.SystemClock.uptimeMillis(), action, fingers,
                properties, coords, 0, 0, 1, 1, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { scroll.dispatchTouchEvent(event); }
        finally { event.recycle(); }
    }

    @Test public void sidePanStopsOnReleaseAndTwoFingerScrollKeepsColumn() {
        var runner = InstrumentationRegistry.getInstrumentation();
        runner.runOnMainSync(() -> {
            var context = runner.getTargetContext();
            var scroll = new TerminalScrollView(context);
            var width = new TerminalScrollView.Width(context);
            var output = new TerminalScrollView.Output(context);
            width.addView(output);
            scroll.addView(width);
            String lines = ("x".repeat(150) + "\n").repeat(160);
            output.setText(lines);
            layout(scroll);
            scroll.scrollTo(0, 800);
            long now = android.os.SystemClock.uptimeMillis();
            drag(scroll, now, 0, 550, 250, 1);
            drag(scroll, now, 2, 300, 310, 1);
            drag(scroll, now, 2, 200, 360, 1);
            drag(scroll, now, 1, 200, 360, 1);
            assertEquals(350, width.getScrollX());
            assertEquals(800, scroll.getScrollY());
            width.computeScroll();
            assertEquals(350, width.getScrollX());
            drag(scroll, now, 0, 200, 200, 1);
            drag(scroll, now, 5 | (1 << 8), 200, 200, 2);
            drag(scroll, now, 2, 300, 400, 2);
            drag(scroll, now, 6 | (1 << 8), 300, 400, 2);
            drag(scroll, now, 1, 300, 400, 1);
            assertEquals(400, scroll.getScrollY());
            assertEquals(350, width.getScrollX());
            int oldHeight = output.getHeight();
            scroll.beforePrepend();
            output.setText("earlier\n".repeat(100) + lines);
            layout(scroll);
            assertEquals(400 + output.getHeight() - oldHeight, scroll.getScrollY());
            assertEquals(350, width.getScrollX());
            scroll.latest();
            layout(scroll);
            assertEquals(0, width.getScrollX());
            assertFalse(scroll.reading(output));
        });
    }

    @Test public void wrapKeepsIndentationWithoutChangingCopiedText() {
        var paint = new android.text.TextPaint();
        paint.setTypeface(android.graphics.Typeface.MONOSPACE);
        paint.setTextSize(20);
        var source = new android.text.SpannableString("• The combined release is ready\n    ▸ Running git status\nplain");
        var color = new android.text.style.ForegroundColorSpan(0xff112233);
        source.setSpan(color, 2, 5, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        var wrapped = (android.text.Spanned) TerminalScrollView.alignRows(source, paint, true);
        var type = android.text.style.LeadingMarginSpan.class;
        var margins = wrapped.getSpans(0, wrapped.length(), type);
        assertEquals(2, margins.length);
        assertEquals(0, margins[0].getLeadingMargin(true));
        assertEquals(Math.round(paint.measureText("• ")), margins[0].getLeadingMargin(false));
        assertEquals(Math.round(paint.measureText("    ▸ ")), margins[1].getLeadingMargin(false));
        assertEquals(source.toString(), wrapped.toString());
        var plain = (android.text.Spanned) TerminalScrollView.alignRows(wrapped, paint, false);
        assertEquals(0, plain.getSpans(0, plain.length(), type).length);
        assertEquals(2, plain.getSpanStart(color));
        assertEquals(source.toString(), plain.toString());
    }

    @Test public void wrappedTerminalHoldsFrameForDragAndSelection() {
        var runner = InstrumentationRegistry.getInstrumentation();
        runner.runOnMainSync(() -> {
            var context = runner.getTargetContext();
            var scroll = new TerminalScrollView(context);
            var output = new TerminalScrollView.Output(context);
            output.setHorizontallyScrolling(false);
            scroll.addView(output);
            scroll.beforeFrame(true);
            output.setText("long line with embedded spaces ".repeat(350));
            layout(scroll);
            assertTrue(scroll.getScrollY() > 0);
            assertFalse(scroll.reading(output));
            long now = android.os.SystemClock.uptimeMillis();
            int bottom = scroll.getScrollY();
            int[] actions = {0, 2, 2, 1};
            for (int i = 0; i < actions.length; i++) {
                var event = android.view.MotionEvent.obtain(now, now + i * 20, actions[i], 200, 120 + i * 150, 0);
                scroll.dispatchTouchEvent(event);
                event.recycle();
                assertTrue(scroll.reading(output));
            }
            assertTrue(scroll.getScrollY() < bottom);
            scroll.latest();
            layout(scroll);
            assertFalse(scroll.reading(output));
            var text = (android.text.Spannable) output.getText();
            android.text.Selection.setSelection(text, 0, 9);
            assertTrue(scroll.reading(output));
            android.text.Selection.removeSelection(text);
            assertFalse(scroll.reading(output));
        });
    }

    @Test public void focusedOutputCannotPullLiveSessionToFirstLine() {
        var runner = InstrumentationRegistry.getInstrumentation();
        var target = new TerminalScrollView[1];
        runner.runOnMainSync(() -> {
            var context = runner.getTargetContext();
            var scroll = new TerminalScrollView(context);
            target[0] = scroll;
            scroll.setFillViewport(true);
            var horizontal = new HorizontalScrollView(context);
            var output = new TerminalScrollView.Output(context);
            horizontal.addView(output);
            scroll.addView(horizontal);
            output.setText("history\n".repeat(400) + "Idle");
            layout(scroll);
            assertTrue(output.requestFocusFromTouch());
            scroll.scrollTo(0, 515);
            scroll.beforeFrame(true);
            output.setText("history\n".repeat(400) + "Starting");
            layout(scroll);
            output.onPreDraw();
            assertEquals(515, scroll.getScrollY());
            scroll.fling(-6000);
            scroll.latest();
            layout(scroll);
            for (int i = 0; i < 4; i++) {
                scroll.beforeFrame(true);
                output.setText("history\n".repeat(401 + i) + "Working " + i);
                layout(scroll);
                output.onPreDraw();
                scroll.computeScroll();
                assertFalse("Frame " + i + " left the bottom", scroll.canScrollVertically(1));
            }
        });
        // A cursor request can start a smooth scroll after layout is complete.
        android.os.SystemClock.sleep(350);
        runner.runOnMainSync(() -> {
            target[0].computeScroll();
            assertFalse("A deferred scroll left the bottom", target[0].canScrollVertically(1));
        });
    }

    @Test public void namesAreNotShellTitlesAndOrderIsStable() throws Exception {
        var items = new JSONArray();
        for (String id : new String[] {"b","a"}) {
            items.put(new JSONObject().put("id",id).put("workspaceID", "project")
                    .put("title","an unrelated command").put("directory","/repo/path")
                    .put("workspaceName","Mobile").put("gitBranch","feat/test")
                    .put("isRunning",true).put("activity","idle").put("uploadLimitBytes",67108864));
        }
        items.put(new JSONObject().put("id","c").put("title","some command")
                .put("directory","/old/Docs").put("isRunning",false));
        var sessions = TerminalClient.decodeSessions(items);
        assertEquals("b", sessions.get(0).id());
        assertEquals("Mobile", sessions.get(0).title());
        assertEquals("Mobile · 2", sessions.get(1).title());
        assertEquals("Idle", sessions.get(1).status());
        assertEquals("feat/test", sessions.get(1).branch());
        assertEquals(64, sessions.get(1).limitMB());
        assertEquals("Docs", sessions.get(2).title());
        assertEquals(16, sessions.get(2).limitMB());
    }

    @Test public void groupsPanesByDesktopWorkspaceWithoutMixingSharedFolders() throws Exception {
        var items = new JSONArray();
        for (String id : new String[]{"left", "right", "below", "other"}) {
            items.put(new JSONObject().put("id", id)
                    .put("workspaceID", id.equals("other") ? "second" : "first")
                    .put("workspaceName", "Same name").put("directory", "/shared")
                    .put("gitBranch", id.equals("right") ? "mobile-fix" : "main").put("isRunning", true));
        }
        var groups = ControlActivity.workspacePanes(TerminalClient.decodeSessions(items), "mobile-fix");
        assertEquals(java.util.List.of("first"), new java.util.ArrayList<>(groups.keySet()));
        assertEquals(java.util.List.of("left", "right", "below"),
                groups.get("first").stream().map(TerminalClient.Terminal::id)
                        .collect(java.util.stream.Collectors.toList()));
        assertEquals(3, groups.get("first").get(2).paneNumber());
    }

    @Test public void paneTilesRespectPhoneWidthAndLargeType() throws Exception {
        assertEquals(2, ControlActivity.paneColumns(393, 1f));
        assertEquals(1, ControlActivity.paneColumns(320, 1f));
        assertEquals(1, ControlActivity.paneColumns(393, 1.5f));

        var items = new JSONArray();
        for (int i = 1; i <= 4; i++) {
            items.put(new JSONObject().put("id", "pane-" + i).put("workspaceID", "demo")
                    .put("workspaceName", "Demo").put("directory", "/repo")
                    .put("activity", i == 2 ? "blocked" : "idle").put("isRunning", true));
        }
        var panes = TerminalClient.decodeSessions(items);
        try (var scenario = androidx.test.core.app.ActivityScenario.launch(ControlActivity.class)) {
            scenario.onActivity(activity -> {
                var card = new android.widget.LinearLayout(activity);
                card.setOrientation(android.widget.LinearLayout.VERTICAL);
                activity.addPaneTiles(card, panes);
                var config = activity.getResources().getConfiguration();
                int columns = ControlActivity.paneColumns(config.screenWidthDp, config.fontScale);
                assertEquals(4 / columns, card.getChildCount());
                for (int i = 0; i < 4; i++) {
                    var row = (android.view.ViewGroup) card.getChildAt(i / columns);
                    var tile = (android.view.ViewGroup) row.getChildAt(i % columns);
                    assertTrue(tile.isClickable());
                    assertEquals("Terminal " + (i + 1), ((android.widget.TextView) tile.getChildAt(0)).getText());
                    assertEquals(i == 1 ? "Needs input" : "Idle", ((android.widget.TextView) tile.getChildAt(1)).getText());
                }
            });
        }
    }

    @Test public void accountLinksUseProjectAndItemType() throws Exception {
        String id = "00000000-0000-4000-8000-000000000001";
        var links = new JSONArray().put(new JSONObject().put("project_id", id).put("workspace_id", "chosen").put("active", true)
                .put("task_ids", new JSONArray().put("task")).put("issue_ids", new JSONArray().put("issue")));
        var project = OmnixWorkspaceDirectory.project(links, id);
        assertEquals("chosen", project.space());
        assertTrue(project.assigned("Tasks", "task"));
        assertTrue(project.assigned("GitHub", "issue"));
        assertFalse(project.assigned("Tasks", "issue"));
        assertFalse(OmnixWorkspaceDirectory.project(links, "unrelated").hasWork());
        assertEquals("https://github.com/sample/project/issues/42",
                OmnixWorkspaceDirectory.githubIssueURL(new JSONObject().put("issue_number", 42), "sample/project"));
    }

    @Test public void decodesNestedAndFlatOmnixSpaces() throws Exception {
        String parent = "09d90f51-fc57-4a16-8410-f91c1aacf34d";
        String child = "09d90f51-fc57-4a16-8410-f91c1aacf35e";
        JSONObject nested = new JSONObject().put("id", child).put("name", "Release");
        var response = new JSONArray().put(new JSONObject().put("id", parent).put("name", "Engineering")
                .put("parent_workspace_id", JSONObject.NULL).put("subspaces", new JSONArray().put(nested)))
                .put(new JSONObject().put("id", child).put("name", "Release").put("parent_workspace_id", parent));
        var spaces = OmnixWorkspaceDirectory.decodeSpaces(response);
        assertEquals(2, spaces.size());
        assertEquals("", spaces.get(0).parentID());
        assertEquals(parent, spaces.get(1).parentID());
    }

    @Test public void decodesQrFromLargePhotoSelectedByUri() throws Exception {
        String code = new Pairing("example.com", 1234, new byte[32], true).link();
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        var file = java.io.File.createTempFile("omux-photo-", ".png", context.getCacheDir());
        var bitmap = android.graphics.Bitmap.createBitmap(2400, 2400, android.graphics.Bitmap.Config.ARGB_8888);
        try {
            bitmap.eraseColor(0xffeeeeee);
            var qr = new QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, 216, 216);
            for (int y = 0; y < 216; y++) for (int x = 0; x < 216; x++) {
                bitmap.setPixel(2130 + x, 2120 + y, qr.get(x, y) ? 0xff000000 : 0xffffffff);
            }
            try (var output = new java.io.FileOutputStream(file)) {
                assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output));
            }
            assertEquals(code, PairingScannerActivity.decodePhoto(context.getContentResolver(),
                    android.net.Uri.fromFile(file)));
        } finally {
            bitmap.recycle();
            file.delete();
        }
    }

    @Test public void githubIssuesWithoutHtmlLinkCanUseTheirWorkspaceRepository() throws Exception {
        JSONObject issue = new JSONObject().put("number", 12);
        assertEquals("https://github.com/sample/project/issues/12",
                OmnixWorkspaceDirectory.githubIssueURL(issue, "sample/project"));
        assertEquals("", OmnixWorkspaceDirectory.githubIssueURL(issue, "outside.com@sample/project"));
    }

    @Test public void invertedScreenshotWithSmallQrIsReadable() throws Exception {
        String code = new Pairing("example.com", 1234, new byte[32], true).link();
        var qr = new QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, 360, 360);
        int[] pixels = new int[1080 * 2400];
        for (int y = 0; y < 360; y++) for (int x = 0; x < 360; x++)
            pixels[(y + 960) * 1080 + 450 + x] = qr.get(x,y) ? 0xffffffff : 0xff000000;
        assertEquals(code, PairingScannerActivity.decodePairingCode(new RGBLuminanceSource(1080, 2400, pixels)));
    }

    // Explicit instrumentation opt-in on a clean emulator with the optional ARM64 helper.
    @Test public void privateNetworkFollowsForegroundAndStopsOnOptOut() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("embeddedNetwork")));
        try (var scenario = androidx.test.core.app.ActivityScenario.launch(ControlActivity.class)) {
            var ref = new java.util.concurrent.atomic.AtomicReference<EmbeddedNetwork>();
            scenario.onActivity(activity -> {
                var node = EmbeddedNetwork.install(activity.getApplication());
                ref.set(node);
                assertTrue(node.available());
                assertFalse(node.running());
                node.setAutomatic(true);
                assertTrue(node.running());
            });
            try {
                Thread.sleep(1300);
                assertTrue(ref.get().running());
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED);
                Thread.sleep(1500);
                assertFalse(ref.get().running());
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED);
                assertTrue(ref.get().running());
            } finally {
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> ref.get().setAutomatic(false));
            }
            assertFalse(ref.get().running());
        }
    }
}
